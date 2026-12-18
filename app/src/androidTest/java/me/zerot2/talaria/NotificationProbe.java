package me.zerot2.talaria;

import android.app.Activity;
import android.app.Instrumentation;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;

/** Test APK only. A ticking chronometer prevents the shell UI dump from ever becoming idle. */
public final class NotificationProbe extends Instrumentation {
    private String title;

    @Override public void onCreate(Bundle arguments) {
        title = arguments.getString("title", "");
        start();
    }

    private final Bundle result = new Bundle();

    @Override public void onStart() {
        android.app.UiAutomation automation = getUiAutomation();
        android.accessibilityservice.AccessibilityServiceInfo info = automation.getServiceInfo();
        info.flags |= android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
                | android.accessibilityservice.AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;
        automation.setServiceInfo(info);
        long deadline = SystemClock.uptimeMillis() + 20000;
        while (SystemClock.uptimeMillis() < deadline) {
            for (android.view.accessibility.AccessibilityWindowInfo window : automation.getWindows()) {
                AccessibilityNodeInfo root = window.getRoot();
                if (root == null || !"com.android.systemui".equals(String.valueOf(root.getPackageName()))) continue;
                result.putBoolean("shade", true);
                if (findRow(root)) {
                    finish(Activity.RESULT_OK, result);
                    return;
                }
            }
            SystemClock.sleep(250);
        }
        finish(Activity.RESULT_CANCELED, result);
    }

    private boolean findRow(AccessibilityNodeInfo node) {
        if (node == null) return false;
        if ("com.android.systemui:id/expandableNotificationRow".equals(node.getViewIdResourceName())) {
            Rect bounds = new Rect();
            if (inspect(node, bounds) && !bounds.isEmpty()) {
                result.putString("notice", bounds.centerX() + "," + bounds.centerY());
                return true;
            }
        }
        for (int i = 0; i < node.getChildCount(); i++) if (findRow(node.getChild(i))) return true;
        return false;
    }

    private boolean inspect(AccessibilityNodeInfo node, Rect bounds) {
        if (node == null) return false;
        String text = String.valueOf(node.getText());
        if (text.contains(title) && node.isVisibleToUser()) {
            node.getBoundsInScreen(bounds);
            result.putBoolean("titleFound", true);
        }
        boolean calls = text.matches(".*Tool calls: [0-9]+.*") && node.isVisibleToUser();
        if (calls) result.putBoolean("counter", true);
        for (int i = 0; i < node.getChildCount(); i++) calls |= inspect(node.getChild(i), bounds);
        return calls;
    }
}
