package com.helmd.oneticket.automation;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.os.Build;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.helmd.oneticket.automation.DamaiFlowEngine.Decision;
import com.helmd.oneticket.automation.DamaiFlowEngine.DecisionType;
import com.helmd.oneticket.automation.DamaiFlowEngine.Step;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.*;

/** A real sequence of Android widget state changes, exclusively inside the offline test fixture. */
@RunWith(AndroidJUnit4.class)
public class FixtureFlowTest {
    private static final String FIXTURE = "com.helmd.mockdamai.fixture";

    private static final class Frame implements AutoCloseable {
        final List<UiNode> nodes = new ArrayList<>();
        final List<AccessibilityNodeInfo> handles = new ArrayList<>();

        Frame(UiAutomation ui) {
            AccessibilityNodeInfo root = ui.getRootInActiveWindow();
            if (root == null) return;
            if (!FIXTURE.contentEquals(root.getPackageName())) {
                root.recycle();
                return;
            }
            collect(root, "", "0");
        }

        void collect(AccessibilityNodeInfo node, String ancestors, String path) {
            assertEquals(FIXTURE, String.valueOf(node.getPackageName()));
            handles.add(node);
            UiNode n = DamaiAccessibilityService.snapshot(node, ancestors, path, new Rect());
            // Use the canonical resource namespace only in the in-memory test snapshot.
            n.resourceId = n.resourceId.replace(FIXTURE + ":id/", "cn.damai:id/");
            nodes.add(n);
            String next = ancestors + (n.resourceId.isEmpty() ? "" : "|" + n.resourceId + "|");
            for (int i = 0; i < node.getChildCount(); i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) collect(child, next, path + "/" + i);
            }
        }

        @SuppressWarnings("deprecation")
        @Override public void close() {
            for (AccessibilityNodeInfo node : handles) node.recycle();
        }
    }

    @Test public void chooseTwoTicketsAndTwoViewersThenStopBeforeSubmit() throws Exception {
        Instrumentation inst = InstrumentationRegistry.getInstrumentation();
        Context target = inst.getTargetContext();
        assertEquals("com.helmd.oneticket.review", target.getPackageName());
        UiAutomation ui = Build.VERSION.SDK_INT >= 24
                ? inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
                : inst.getUiAutomation();
        AccessibilityServiceInfo info = ui.getServiceInfo();
        int originalFlags = info.flags;
        info.flags |= AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
                | AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS;
        ui.setServiceInfo(info);
        try {
            target.startActivity(new Intent().setClassName(FIXTURE, "com.helmd.mockdamai.MockDamaiActivity")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            DamaiFlowEngine.Config cfg = new DamaiFlowEngine.Config();
            cfg.count = 2;
            cfg.viewers.add("Alice");
            cfg.viewers.add("Bob");
            cfg.priceText = "680元";
            cfg.autoSubmit = false;
            long start = SystemClock.elapsedRealtime();
            DamaiFlowEngine engine = new DamaiFlowEngine(cfg, start);
            List<Step> actions = new ArrayList<>();
            List<Step> expected = Arrays.asList(Step.ENTRY, Step.TIER, Step.QUANTITY, Step.CONFIRM, Step.VIEWER, Step.VIEWER);
            Decision decision = null;
            while (SystemClock.elapsedRealtime() - start < 15000L) {
                SystemClock.sleep(90);
                try (Frame first = new Frame(ui)) {
                    if (first.nodes.isEmpty()) continue;
                    decision = engine.evaluate(first.nodes, SystemClock.elapsedRealtime());
                    if (decision.terminal()) break;
                    if (decision.type != DecisionType.CLICK) continue;
                    assertTrue("Unexpected extra action", actions.size() < expected.size());
                    assertEquals(expected.get(actions.size()), decision.step);
                    UiNode candidate = AppAutomationCoordinator.clickable(first.nodes, decision);
                    assertNotNull("No clickable node for " + decision.step, candidate);
                    int index = first.nodes.indexOf(candidate);
                    try (Frame fresh = new Frame(ui)) {
                        assertTrue("Window changed before " + decision.step,
                                AppAutomationCoordinator.samePage(first.nodes, fresh.nodes));
                        AccessibilityNodeInfo node = fresh.handles.get(index);
                        assertEquals(FIXTURE, String.valueOf(node.getPackageName()));
                        assertTrue(node.refresh() && node.isClickable() && node.isEnabled() && node.isVisibleToUser());
                        boolean delivered = node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                        engine.onTapResult(decision.sequence, delivered);
                        assertTrue("Action rejected for " + decision.step, delivered);
                        actions.add(decision.step);
                    }
                }
            }
            assertNotNull("Fixture window was not visible", decision);
            assertEquals(decision.message, expected, actions);
            assertTrue(decision.message, decision.ready);
            assertNull(decision.node);
            assertTrue(engine.evaluate(new ArrayList<>(), SystemClock.elapsedRealtime()).ready);
        } finally {
            info.flags = originalFlags;
            ui.setServiceInfo(info);
        }
    }
}
