package dev.marx.shaderfx;

import android.accessibilityservice.AccessibilityService;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Rect;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.ArrayList;
import java.util.List;

/**
 * Neko ledges (scope.md 2026-11-11): on SystemUI's request (broadcast LEDGES_REQUEST) walk the app windows once and
 * reply with the top edges of visible elements as ledges (x0, x1, y triples, screen px). Bounds only, never text;
 * no event handling, nothing continuous.
 */
public final class LedgeService extends AccessibilityService {
    static final String ACTION_REQUEST = "dev.marx.shaderfx.LEDGES_REQUEST";
    static final String ACTION_REPLY = "dev.marx.shaderfx.LEDGES";
    private static final int MAX = 240, MIN_W = 70, MIN_Y = 180;

    private final BroadcastReceiver rx = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent in) {
            float[] v;
            try {
                v = collect();
            } catch (Throwable t) {
                Log.w(ShaderFx.TAG, "ledges: " + t);
                v = new float[0];
            }
            sendBroadcast(new Intent(ACTION_REPLY).setPackage("com.android.systemui")
                    .putExtra("ledges", v).putExtra("id", in.getLongExtra("id", 0L)));
        }
    };

    @Override
    protected void onServiceConnected() {
        registerReceiver(rx, new IntentFilter(ACTION_REQUEST), Context.RECEIVER_EXPORTED);
        Log.i(ShaderFx.TAG, "ledges: service connected");
    }

    @Override
    public void onDestroy() {
        try { unregisterReceiver(rx); } catch (Throwable ignored) { }
        super.onDestroy();
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent e) { }
    @Override public void onInterrupt() { }

    private float[] collect() {
        int sw = getResources().getDisplayMetrics().widthPixels, sh = getResources().getDisplayMetrics().heightPixels;
        List<float[]> out = new ArrayList<>();
        Rect r = new Rect();
        for (AccessibilityWindowInfo w : getWindows()) {
            if (w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
            AccessibilityNodeInfo root = w.getRoot();
            if (root == null) continue;
            ArrayList<AccessibilityNodeInfo> stack = new ArrayList<>();
            stack.add(root);
            int visited = 0;
            while (!stack.isEmpty() && visited < 1500 && out.size() < MAX) {
                AccessibilityNodeInfo n = stack.remove(stack.size() - 1);
                visited++;
                if (n == null || !n.isVisibleToUser()) continue;
                n.getBoundsInScreen(r);
                boolean container = r.width() > 0.92f * sw && r.height() > 0.35f * sh;
                if (!container && r.width() >= MIN_W && r.height() >= 12 && r.top >= MIN_Y && r.top < sh - 40) {
                    out.add(new float[]{Math.max(0, r.left), Math.min(sw, r.right), r.top});
                }
                for (int i = n.getChildCount() - 1; i >= 0; i--) stack.add(n.getChild(i));
            }
        }
        // merge near-duplicates (same top within 4 px and overlapping)
        List<float[]> m = new ArrayList<>();
        for (float[] a : out) {
            boolean merged = false;
            for (float[] b : m) {
                if (Math.abs(a[2] - b[2]) <= 4f && a[0] <= b[1] && b[0] <= a[1]) {
                    b[0] = Math.min(a[0], b[0]); b[1] = Math.max(a[1], b[1]); merged = true; break;
                }
            }
            if (!merged) m.add(a);
        }
        float[] v = new float[m.size() * 3];
        for (int i = 0; i < m.size(); i++) System.arraycopy(m.get(i), 0, v, i * 3, 3);
        return v;
    }
}
