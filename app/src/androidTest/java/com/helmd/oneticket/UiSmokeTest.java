package com.helmd.oneticket;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.closeSoftKeyboard;
import static androidx.test.espresso.action.ViewActions.replaceText;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.action.ViewActions.typeText;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.hamcrest.Matchers.containsString;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.helmd.oneticket.core.ClockSync;
import com.helmd.oneticket.core.ConfigStore;
import com.helmd.oneticket.core.RunPlan;
import com.helmd.oneticket.core.TaskConfig;
import com.helmd.oneticket.core.TaskRepository;
import com.helmd.oneticket.service.ScheduleAlarmReceiver;
import com.helmd.oneticket.util.AlarmScheduler;
import android.content.Intent;

import android.content.Context;
import android.view.View;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.LargeTest;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/** On-device UI smoke tests: page switching, clean config save/restore, channel forms and self-test. */
@RunWith(AndroidJUnit4.class)
@LargeTest
public class UiSmokeTest {
    private ActivityScenario<MainActivity> scenario;

    @Before public void setUp() {
        Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.helmd.oneticket.review", app.getPackageName());
        app.getSharedPreferences("oneticket_ui", Context.MODE_PRIVATE).edit().putBoolean("tutorial_seen", true).commit();
        app.getSharedPreferences("oneticket_prefs", Context.MODE_PRIVATE).edit().clear().commit();
        app.getSharedPreferences("oneticket_vault", Context.MODE_PRIVATE).edit().clear().commit();
        TaskRepository.INSTANCE.resetIdle("测试准备");
        scenario = ActivityScenario.launch(MainActivity.class);
    }

    @After public void tearDown() {
        if (scenario != null) scenario.close();
        Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();
        if (!app.getPackageName().equals("com.helmd.oneticket.review")) return;
        AlarmScheduler.cancel(app);
        RunPlan active = ConfigStore.active();
        if (active != null) ConfigStore.clear(app, active.id);
    }

    @Test public void tabsConfigSaveHomeAndSelfTest() {
        onView(withId(R.id.tvHeroStatus)).check(matches(withText("还没开始")));
        onView(withId(R.id.nav_config)).perform(click());
        onView(withId(R.id.page_config)).check(matches(isDisplayed()));
        onView(withId(R.id.switchAutoPick)).perform(scrollTo(), click());
        onView(withId(R.id.etAppViewers)).perform(scrollTo(), replaceText("Alice,Bob"), closeSoftKeyboard());
        onView(withId(R.id.etAppPriceIndex)).perform(scrollTo(), replaceText("1"), closeSoftKeyboard());
        onView(withId(R.id.btnSaveConfig)).perform(scrollTo(), click());
        onView(withId(R.id.nav_home)).perform(click());
        onView(withId(R.id.tvSummaryDetail)).check(matches(withText(containsString("已指定 2 位"))));
        onView(withId(R.id.tvSummaryDetail)).check(matches(withText(containsString("票档序号 1"))));
        onView(withId(R.id.nav_help)).perform(click());
        onView(withId(R.id.page_help)).check(matches(isDisplayed()));
        onView(withText("大麦 App 抢票")).check(matches(isDisplayed()));
        onView(withId(R.id.nav_tools)).perform(click());
        onView(withId(R.id.page_tools)).check(matches(isDisplayed()));
        onView(withId(R.id.btnSelfTest)).perform(scrollTo(), click());
        onView(withId(R.id.tvSelfTest)).check(matches(withText(containsString("21 项通过"))));
    }

    @Test public void channelFormsShowCorrectFieldsWithoutCrashing() {
        onView(withId(R.id.nav_config)).perform(click());
        onView(withId(R.id.chipBiliDm)).perform(click());
        onView(withId(R.id.modeRow)).check(matches(isDisplayed()));
        scenario.onActivity(a -> {
            assertEquals(View.VISIBLE, a.findViewById(R.id.buyerSection).getVisibility());
            assertEquals(View.GONE, a.findViewById(R.id.appTargetSection).getVisibility());
        });
        onView(withId(R.id.btnModeMonitor)).perform(click());
        scenario.onActivity(a -> assertEquals(View.GONE, a.findViewById(R.id.buyerSection).getVisibility()));
        onView(withId(R.id.chipDmMonitor)).perform(click());
        scenario.onActivity(a -> {
            assertEquals(View.VISIBLE, a.findViewById(R.id.apiTargetSection).getVisibility());
            assertEquals(View.GONE, a.findViewById(R.id.appTargetSection).getVisibility());
            assertEquals(View.VISIBLE, a.findViewById(R.id.monitorAdvancedSection).getVisibility());
        });
        onView(withId(R.id.chipMaoyan)).perform(click());
        onView(withId(R.id.chipFenwandao)).perform(click());
        onView(withId(R.id.chipPxq)).perform(click());
        onView(withId(R.id.chipDamaiApp)).perform(click());
        scenario.onActivity(a -> {
            assertEquals(View.VISIBLE, a.findViewById(R.id.appTargetSection).getVisibility());
            assertEquals(View.GONE, a.findViewById(R.id.strategyCard).getVisibility());
        });
        onView(withId(R.id.page_config)).check(matches(isDisplayed()));
    }

    @Test public void savedAppConfigSurvivesRecreation() {
        onView(withId(R.id.nav_config)).perform(click());
        onView(withId(R.id.switchAutoPick)).perform(scrollTo(), click());
        onView(withId(R.id.etAppViewers)).perform(scrollTo(), replaceText("张三,李四"), closeSoftKeyboard());
        onView(withId(R.id.etAppPriceIndex)).perform(scrollTo(), replaceText("2"), closeSoftKeyboard());
        onView(withId(R.id.btnSaveConfig)).perform(scrollTo(), click());
        scenario.recreate();
        onView(withId(R.id.tvHeroStatus)).check(matches(withText("还没开始")));
        onView(withId(R.id.tvSummaryDetail)).check(matches(withText(containsString("已指定 2 位"))));
        onView(withId(R.id.tvSummaryDetail)).check(matches(withText(containsString("票档序号 2"))));
        onView(withId(R.id.nav_config)).perform(click());
        onView(withId(R.id.etAppPriceIndex)).check(matches(withText("2")));
        onView(withId(R.id.etAppViewers)).check(matches(withText("张三,李四")));
    }

    @Test public void rapidNavigationAndRepeatedSelfTestDoNotCrash() {
        for (int round = 0; round < 5; round++) {
            onView(withId(R.id.nav_config)).perform(click());
            onView(withId(R.id.nav_help)).perform(click());
            onView(withId(R.id.nav_tools)).perform(click());
            onView(withId(R.id.nav_home)).perform(click());
        }
        onView(withId(R.id.nav_tools)).perform(click());
        onView(withId(R.id.btnSelfTest)).perform(scrollTo(), click());
        onView(withId(R.id.btnSelfTest)).perform(scrollTo(), click());
        onView(withId(R.id.tvSelfTest)).check(matches(withText(containsString("21 项通过"))));
        scenario.recreate();
        onView(withId(R.id.tvHeroStatus)).check(matches(withText("还没开始")));
    }

    @Test public void editingDraftCannotChangeArmedTimeAndStopInvalidatesAlarm() throws Exception {
        Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();
        TaskConfig cfg = new TaskConfig();
        cfg.startAt = ClockSync.nowMs() + 3600_000L;
        cfg.appEvent = "第一次演出";
        long firstTime = cfg.startAt;
        RunPlan plan = ConfigStore.arm(app, cfg, "");
        assertTrue(plan.scheduled);
        if (AlarmScheduler.canScheduleExact(app)) assertTrue(AlarmScheduler.schedule(app, plan));
        cfg.startAt += 55_000L;
        cfg.appEvent = "第二次演出";
        assertTrue(ConfigStore.save(app, cfg));
        assertEquals(firstTime + 55_000L, ConfigStore.load(app).startAt);
        assertEquals(firstTime, ConfigStore.active().target);
        assertEquals("第一次演出", ConfigStore.active().task().appEvent);
        assertNull(ConfigStore.claim(app, "stale"));
        scenario.recreate();
        onView(withId(R.id.tvSummaryTitle)).check(matches(withText(containsString("第一次演出"))));
        onView(withId(R.id.btnStop)).perform(scrollTo(), click());
        assertNull(ConfigStore.active());
        Intent stale = new Intent(ScheduleAlarmReceiver.ACTION_FIRE).putExtra(RunPlan.EXTRA_ID, plan.id);
        new ScheduleAlarmReceiver().onReceive(app, stale);
        assertFalse(TaskRepository.INSTANCE.current().active());
        assertNull(ConfigStore.active());
        assertNull(ConfigStore.claim(app, plan.id));
    }

    @Test public void migratesPlaintextAndDisablesLegacyAutoSubmit() {
        Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();
        android.content.SharedPreferences old = app.getSharedPreferences("oneticket_prefs", Context.MODE_PRIVATE);
        String fixture = "{\"appViewers\":\"示例人名\",\"autoSubmit\":true}";
        assertTrue(old.edit().putString("config", fixture).commit());
        TaskConfig cfg = ConfigStore.load(app);
        assertEquals("示例人名", cfg.appViewers);
        assertFalse(cfg.autoSubmit);
        assertFalse(old.contains("config"));
        assertFalse(app.getSharedPreferences("oneticket_vault", Context.MODE_PRIVATE)
                .getAll().toString().contains("示例人名"));
        assertEquals("示例人名", ConfigStore.load(app).appViewers);
    }
}
