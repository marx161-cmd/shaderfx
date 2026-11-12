package dev.marx.shaderfx.cutout.hook

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Rect
import android.os.PowerManager
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.os.Looper
import android.view.Choreographer
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import dev.marx.shaderfx.CutoutFx
import dev.marx.shaderfx.cutout.indicator.IndicatorView
import dev.marx.shaderfx.cutout.util.accessibleFieldFromHierarchy
import dev.marx.shaderfx.cutout.util.accessibleField
import dev.marx.shaderfx.cutout.util.log
import java.io.File
import java.lang.reflect.Field
import java.lang.reflect.Proxy
import java.util.Optional
import java.util.concurrent.ConcurrentHashMap

/**
 * Cutout surface (crDroid/GUAKE_TERMUX_SCOPE.md 2026-11-09): phdp's download ring + labels, ported
 * from hxreborn/punch-hole-download-progress (GPL-3.0) onto the legacy Xposed API, minus app icons
 * and the Duo integration. Settings: /data/local/tmp/shaderfx/cutout_prefs.xml (live, polled).
 *
 * Plus the drop-down triggers, starting on the camera cutout (seen by an input monitor, nothing consumed):
 * swipe LEFT -> ACTION_TOGGLE (Guake Termux); swipe RIGHT -> ACTION_PLAYER (Float video, 2026-11-12);
 * TAP -> whichever was swiped to last (Termux after a SystemUI start).
 * Only clearly sideways swipes count, so drags down from the hole still pull the shade.
 */
@SuppressLint("StaticFieldLeak")
object CutoutHook {
    const val ACTION_TOGGLE = "dev.marx.guake.TOGGLE"
    /** Cutout swipe RIGHT (2026-11-12): Float player video drop-down (com.termux.window CutoutReceiver). */
    const val ACTION_PLAYER = "com.termux.window.action.CUTOUT_VIDEO"
    private val PREFS_FILE = File("/data/local/tmp/shaderfx/cutout_prefs.xml")
    private const val CENTRAL_SURFACES_IMPL = "com.android.systemui.statusbar.phone.CentralSurfacesImpl"
    private const val NOTIF_COLLECTION = "com.android.systemui.statusbar.notification.collection.NotifCollection"
    private const val NOTIFICATION_LISTENER = "com.android.systemui.statusbar.NotificationListener"
    private const val TAP_MS = 350L
    private const val TAP_PAD_DP = 14f

    @Volatile private var indicatorView: IndicatorView? = null
    @Volatile private var systemUIContext: Context? = null
    private var powerSaveReceiver: BroadcastReceiver? = null
    private val cancellationReasonField = ConcurrentHashMap<Class<*>, Optional<Field>>()

    @JvmStatic
    fun install(cl: ClassLoader) {
        IndicatorState.init(PREFS_FILE)
        wireCallbacks()
        hookEntry(cl)
        hookNotifications(cl)
    }

    // --- overlay attach (phdp: CentralSurfacesImpl.start) ---------------------------------------
    private fun hookEntry(cl: ClassLoader) {
        val cls = XposedHelpers.findClass(CENTRAL_SURFACES_IMPL, cl)
        XposedBridge.hookAllMethods(cls, "start", object : XC_MethodHook() {
            override fun afterHookedMethod(p: MethodHookParam) {
                if (indicatorView != null || p.args.isNotEmpty()) return
                val ctx = runCatching {
                    p.thisObject.javaClass.accessibleFieldFromHierarchy("mContext")?.get(p.thisObject) as? Context
                }.getOrNull() ?: return log("attach failed: no mContext")
                runCatching {
                    val view = IndicatorView.attach(ctx)
                    indicatorView = view
                    CutoutFx.attach(ctx, object : CutoutFx.RingSource {
                        override fun bounds() = indicatorView?.ringScreenBounds()
                        override fun strokePx() = IndicatorState.strokeWidth * ctx.resources.displayMetrics.density
                        override fun ringColor() = indicatorView?.ringColorNow() ?: IndicatorState.color
                        override fun redraw() { indicatorView?.postInvalidate() }
                        override fun bgColor(): Int {
                            val c = IndicatorState.backgroundRingColor
                            val a = (IndicatorState.backgroundRingOpacity * 255 / 100).coerceIn(0, 255)
                            return (c and 0x00FFFFFF) or (a shl 24)
                        }
                    })
                    systemUIContext = ctx
                    NetworkSpeedMonitor.attach(ctx)
                    registerPowerSave(ctx)
                    startTapMonitor(ctx, cl)
                    log("attached overlay")
                }.onFailure { log("attach failed target=overlay", it) }
            }
        })
        log("hooked CentralSurfacesImpl.start")
    }

    // --- notifications (phdp: NotificationListener + NotifCollection) --------------------------
    private val addHook = object : XC_MethodHook() {
        override fun afterHookedMethod(p: MethodHookParam) {
            for (a in p.args) DownloadProgressHook.processNotificationArg(a, DownloadProgressHook::processNotification)
        }
    }

    private val removeHook = object : XC_MethodHook() {
        override fun afterHookedMethod(p: MethodHookParam) {
            val args = p.args.toList()
            val reason = removalReason(args)
            for (a in args) {
                a ?: continue
                when {
                    DownloadProgressHook.isStatusBarNotification(a) -> DownloadProgressHook.onNotificationRemoved(a, reason)
                    a.javaClass.name.contains("NotificationEntry") ->
                        DownloadProgressHook.sbnFromEntry(a)?.let { DownloadProgressHook.onNotificationRemoved(it, reason) }
                }
            }
        }
    }

    private fun hookNotifications(cl: ClassLoader) {
        runCatching {
            val n = XposedBridge.hookAllMethods(XposedHelpers.findClass(NOTIFICATION_LISTENER, cl), "onNotificationPosted", addHook).size
            log("hooked NotificationListener.onNotificationPosted x$n")
        }.onFailure { log("hook failed NotificationListener", it) }
        // phdp only learns progress from new posts, so after a SystemUI restart the ring stayed blank
        // until the app posted again (2026-11-09). Seed it from everything already showing.
        runCatching {
            val n = XposedBridge.hookAllMethods(XposedHelpers.findClass(NOTIFICATION_LISTENER, cl), "onListenerConnected",
                object : XC_MethodHook() {
                    override fun afterHookedMethod(p: MethodHookParam) {
                        runCatching {
                            val active = XposedHelpers.callMethod(p.thisObject, "getActiveNotifications") as? Array<*>
                            active?.forEach { sbn -> sbn?.let { DownloadProgressHook.processNotification(it) } }
                            log("seeded ring from ${active?.size ?: 0} active notifications")
                        }.onFailure { log("seed failed", it) }
                    }
                }).size
            log("hooked NotificationListener.onListenerConnected x$n (seed)")
        }.onFailure { log("hook failed onListenerConnected", it) }
        runCatching {
            val c = XposedHelpers.findClass(NOTIF_COLLECTION, cl)
            val a = XposedBridge.hookAllMethods(c, "postNotification", addHook).size
            val r = XposedBridge.hookAllMethods(c, "tryRemoveNotification", removeHook).size +
                XposedBridge.hookAllMethods(c, "onNotificationRemoved", removeHook).size
            log("hooked NotifCollection post x$a remove x$r")
        }.onFailure { log("hook failed NotifCollection", it) }
    }

    private fun removalReason(args: List<Any?>): Int {
        if (args.size >= 3) (args[2] as? Int)?.let { return it }
        val entry = args.firstOrNull() ?: return -1
        if (!entry.javaClass.name.contains("NotificationEntry")) return -1
        val f = cancellationReasonField.getOrPut(entry.javaClass) {
            Optional.ofNullable(runCatching { entry.javaClass.accessibleField("mCancellationReason") }.getOrNull())
        }.orElse(null) ?: return -1
        return runCatching { f.getInt(entry) }.getOrDefault(-1)
    }

    // --- cutout tap -> ACTION_TOGGLE ----------------------------------------------------------
    // The camera sits mostly BELOW this phone's 67 px status bar, so a status-bar touch hook
    // misses it. An input monitor (SystemUI's InputMonitorCompat, same as the back gesture) sees
    // every touch on the display without taking it from the app underneath.
    private var tapIsPlayer = false          // a tap repeats the last swipe's target (2026-11-12)
    private var downAt = 0L
    private var downX = 0f
    private var downY = 0f
    private var armed = false
    private var bandArmed = false            // HUD v1: a tap anywhere else in the band calls neko over
    private var monitor: Any? = null
    private var receiver: Any? = null   // keep a strong ref, or the receiver is GC'd

    private fun startTapMonitor(ctx: Context, cl: ClassLoader) {
        if (monitor != null) return
        runCatching {
            val monCls = cl.loadClass("com.android.systemui.shared.system.InputMonitorCompat")
            val lisCls = cl.loadClass("com.android.systemui.shared.system.InputChannelCompat\$InputEventListener")
            val mon = monCls.getConstructor(String::class.java, Int::class.javaPrimitiveType)
                .newInstance("shaderfx-cutout-tap", ctx.display?.displayId ?: 0)
            val listener = Proxy.newProxyInstance(cl, arrayOf(lisCls)) { self, m, args ->
                when (m.name) {
                    "onInputEvent" -> {
                        (args?.getOrNull(0) as? MotionEvent)?.let { e ->
                            runCatching { onTouch(ctx, e) }.onFailure { log("tap check failed", it) }
                        }
                        null
                    }
                    "hashCode" -> System.identityHashCode(self)
                    "equals" -> self === args?.getOrNull(0)
                    "toString" -> "shaderfx-cutout-tap"
                    else -> null
                }
            }
            receiver = monCls.getMethod("getInputReceiver", Looper::class.java, Choreographer::class.java, lisCls)
                .invoke(mon, Looper.getMainLooper(), Choreographer.getInstance(), listener)
            monitor = mon
            log("tap monitor started")
        }.onFailure { log("tap monitor failed", it) }
    }

    /** Player (Float video drop-down) or Termux (Guake). */
    private fun fire(ctx: Context, player: Boolean, how: String) {
        if (player) {
            ctx.sendBroadcast(Intent(ACTION_PLAYER).setPackage("com.termux.window")
                .addFlags(Intent.FLAG_RECEIVER_FOREGROUND or Intent.FLAG_INCLUDE_STOPPED_PACKAGES))
            log("cutout $how -> $ACTION_PLAYER")
        } else {
            // FLAG_RECEIVER_INCLUDE_BACKGROUND (hidden, 0x01000000): manifest receivers (stub2's
            // GuakeReceiver) get the implicit broadcast too, even right after an update (stopped state).
            ctx.sendBroadcast(Intent(ACTION_TOGGLE).addFlags(Intent.FLAG_RECEIVER_FOREGROUND or 0x01000000 or Intent.FLAG_INCLUDE_STOPPED_PACKAGES))
            log("cutout $how -> $ACTION_TOGGLE")
        }
    }

    private fun tapBox(ctx: Context): Rect? {
        // This phone reports NO cutout to Android (FLAG_MASK_DISPLAY_CUTOUT), so phdp draws
        // around its stand-in circle + calibration offsets. The tap box is that same ring.
        val ring = indicatorView?.ringScreenBounds() ?: return null
        val pad = TAP_PAD_DP * ctx.resources.displayMetrics.density
        return Rect((ring.left - pad).toInt(), (ring.top - pad).toInt(), (ring.right + pad).toInt(), (ring.bottom + pad).toInt())
    }

    private fun onTouch(ctx: Context, e: MotionEvent) {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val box = tapBox(ctx)
                armed = box != null && box.contains(e.rawX.toInt(), e.rawY.toInt())
                bandArmed = !armed && e.rawY < CutoutFx.BAND_H && e.rawX > (box?.right ?: 0)
                downAt = SystemClock.uptimeMillis(); downX = e.rawX; downY = e.rawY
            }
            MotionEvent.ACTION_MOVE -> if (armed || bandArmed) {
                val slop = ViewConfiguration.get(ctx).scaledTouchSlop
                val dx = e.rawX - downX; val dy = e.rawY - downY
                if (armed && Math.abs(dx) > 3 * slop && Math.abs(dx) > 2 * Math.abs(dy)) {
                    // sideways swipe from the hole: left = Termux, right = player
                    indicatorView?.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                    tapIsPlayer = dx > 0
                    dev.marx.shaderfx.CutoutFx.onTapTarget(tapIsPlayer)     // idle ring: green player / blue Termux
                    fire(ctx, tapIsPlayer, "swipe")
                    armed = false; bandArmed = false
                } else if (Math.hypot(dx.toDouble(), dy.toDouble()) > slop && !(armed && Math.abs(dx) > Math.abs(dy))) {
                    armed = false; bandArmed = false
                }
            }
            MotionEvent.ACTION_UP -> {
                if (armed && SystemClock.uptimeMillis() - downAt <= TAP_MS) {
                    indicatorView?.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                    fire(ctx, tapIsPlayer, "tap")
                } else if (bandArmed && SystemClock.uptimeMillis() - downAt <= TAP_MS) {
                    CutoutFx.onBandTap(e.rawX)
                }
                armed = false; bandArmed = false
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> { armed = false; bandArmed = false }
        }
    }

    // --- glue (phdp SystemUIHook.wireCallbacks, minus Duo / app icon) ---------------------------
    private fun onView(block: IndicatorView.() -> Unit) {
        indicatorView?.let { v -> v.post { v.block() } }
    }

    private fun haptic() {
        if (!IndicatorState.enabled || !IndicatorState.hooksFeedback) return
        onView { performHapticFeedback(HapticFeedbackConstants.CONFIRM) }
    }

    private fun wireCallbacks() {
        DownloadProgressHook.onProgressChanged = { pr -> onView { progress = pr; CutoutFx.onProgress(pr) } }
        DownloadProgressHook.onDownloadComplete = { haptic(); onView { progress = 100; CutoutFx.onProgress(100) } }
        DownloadProgressHook.onDownloadCancelled = { onView { showError(); CutoutFx.onError() } }
        DownloadProgressHook.onDictation = { st -> onView { CutoutFx.onDictation(st) } }
        DownloadProgressHook.onActiveCountChanged = { count ->
            onView { activeDownloadCount = count; CutoutFx.onCount(count) }
            if (count > 0) NetworkSpeedMonitor.start() else NetworkSpeedMonitor.stop()
        }
        DownloadProgressHook.onFilenameChanged = { f -> onView { currentFilename = f; CutoutFx.onName(f) } }
        DownloadProgressHook.onPackageChanged = { p -> onView { currentPackageName = p } }
        DownloadProgressHook.onActivity = { onView { touchActivity() } }
        NetworkSpeedMonitor.onSpeedChanged = { s -> onView { currentSpeed = s } }

        IndicatorState.onAppVisibilityChanged = { vis -> onView { appVisible = vis } }
        IndicatorState.onTestProgressChanged = { pr -> onView { progress = pr; CutoutFx.onProgress(pr) } }
        IndicatorState.onPreviewTriggered = { onView { startDynamicPreviewAnim() } }
        IndicatorState.onGeometryPreviewTriggered = {
            val autoHide = !IndicatorState.persistentPreviewActive
            onView { showStaticPreviewAnim(autoHide) }
        }
        IndicatorState.onDownloadComplete = { haptic() }
        IndicatorState.onTestErrorChanged = { err -> if (err) onView { showError(); CutoutFx.onError() } }
        IndicatorState.onClearDownloadsTriggered = { DownloadProgressHook.clearActiveDownloads() }
        IndicatorState.onPersistentPreviewChanged = { en ->
            onView { if (en) showStaticPreviewAnim(autoHide = false) else cancelStaticPreviewAnim() }
        }
    }

    private fun registerPowerSave(ctx: Context) {
        if (powerSaveReceiver != null) return
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                val ps = c.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
                indicatorView?.let { it.post { it.isPowerSaveActive = ps } }
            }
        }
        powerSaveReceiver = r
        runCatching {
            ctx.registerReceiver(r, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED), Context.RECEIVER_EXPORTED)
            indicatorView?.isPowerSaveActive = ctx.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
        }.onFailure { log("register failed power-save", it) }
    }

    fun detach() {
        val ctx = indicatorView?.context ?: systemUIContext
        powerSaveReceiver?.let { r -> runCatching { ctx?.unregisterReceiver(r) } }
        powerSaveReceiver = null
        indicatorView = null
        NetworkSpeedMonitor.stop()
    }
}
