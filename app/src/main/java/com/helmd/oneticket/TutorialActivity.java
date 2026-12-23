package com.helmd.oneticket;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.helmd.oneticket.automation.AppAutomationCoordinator;
import com.helmd.oneticket.automation.ShizukuBridge;
import com.helmd.oneticket.util.AlarmScheduler;

/** In-app onboarding: a live checklist for Shizuku, USB debugging, accessibility and background permissions. */
public class TutorialActivity extends AppCompatActivity {
    private TextView tvSummary;
    private final TextView[] statusViews = new TextView[7];
    private final String[] titles = {
            "启动并授权 Shizuku",
            "打开 USB 调试",
            "允许 OneTicket 使用 Shizuku",
            "开启无障碍服务",
            "允许通知",
            "忽略电池优化",
            "允许闹钟权限"
    };
    private final String[] bodies = {
            "Shizuku 是点开真实大麦按钮的输入工具。手机重启后它会停止；有电脑时，用数据线连接手机，在电脑上双击交付包里的“启动Shizuku-Windows.cmd”，再回到这里。没有电脑时，打开 Shizuku App，按“通过无线调试启动”操作。",
            "打开“开发者选项”，开启“USB 调试”。用数据线连接电脑后，手机上会弹出“允许 USB 调试”，点允许。仅用 Shizuku 的无线调试方式时，可以跳过 USB 数据线这一步。",
            "Shizuku 运行后，点下面的“请求授权”，在弹窗里选择“始终允许”。如果没弹窗，请先确认 Shizuku App 顶部显示“Shizuku 正在运行”。",
            "到系统无障碍设置里，找到“OneTicket 大麦自动选票”并开启。部分手机会自动关闭无障碍服务，重启后请回来检查这一项。",
            "允许通知后，抢票进度和结果会在通知栏显示，工具也能在后台持续运行。",
            "允许忽略电池优化，减少锁屏或后台时被系统暂停。系统弹出提示时请选择允许。",
            "在“时间与提交”里设置定时开售时，需要允许“闹钟和提醒”权限，工具才能在开售前 5 秒唤醒。"
    };

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.parseColor("#F4F8F7"));
        scroll.setFillViewport(true);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(16), dp(20), dp(28));
        scroll.addView(root);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = new TextView(this);
        back.setText("‹ 返回");
        back.setTextSize(16);
        back.setTextColor(getColor(R.color.brand_teal));
        back.setPadding(0, dp(8), dp(12), dp(8));
        back.setOnClickListener(v -> finish());
        header.addView(back);
        TextView heading = new TextView(this);
        heading.setText("使用引导");
        heading.setTextSize(24);
        heading.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        heading.setTextColor(getColor(R.color.ink));
        header.addView(heading);
        root.addView(header);

        TextView intro = new TextView(this);
        intro.setText("按下面的顺序完成设置。每一项右侧会显示当前状态，完成后就可以回首页开始抢票。");
        intro.setTextSize(14);
        intro.setTextColor(getColor(R.color.ink_muted));
        intro.setLineSpacing(dp(3), 1f);
        intro.setPadding(0, dp(6), 0, dp(12));
        root.addView(intro);

        MaterialCardView summary = card();
        tvSummary = new TextView(this);
        tvSummary.setTextSize(17);
        tvSummary.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        tvSummary.setTextColor(getColor(R.color.brand_teal_dark));
        tvSummary.setPadding(dp(16), dp(14), dp(16), dp(14));
        summary.addView(tvSummary);
        root.addView(summary);

        for (int i = 0; i < titles.length; i++) {
            final int step = i;
            MaterialCardView c = card();
            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(dp(16), dp(14), dp(16), dp(14));
            LinearLayout titleRow = new LinearLayout(this);
            titleRow.setOrientation(LinearLayout.HORIZONTAL);
            titleRow.setGravity(Gravity.CENTER_VERTICAL);
            TextView title = new TextView(this);
            title.setText((i + 1) + ". " + titles[i]);
            title.setTextSize(16);
            title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            title.setTextColor(getColor(R.color.ink));
            titleRow.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            statusViews[i] = new TextView(this);
            statusViews[i].setTextSize(13);
            statusViews[i].setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            titleRow.addView(statusViews[i]);
            box.addView(titleRow);

            TextView body = new TextView(this);
            body.setText(bodies[i]);
            body.setTextSize(14);
            body.setTextColor(getColor(R.color.ink_muted));
            body.setLineSpacing(dp(3), 1f);
            body.setPadding(0, dp(6), 0, dp(8));
            box.addView(body);

            MaterialButton btn = new MaterialButton(this);
            btn.setAllCaps(false);
            btn.setTextSize(14);
            btn.setText(actionLabel(i));
            btn.setOnClickListener(v -> handleAction(step));
            box.addView(btn);
            c.addView(box);
            root.addView(c);
        }

        MaterialCardView startCard = card();
        LinearLayout startBox = new LinearLayout(this);
        startBox.setOrientation(LinearLayout.VERTICAL);
        startBox.setPadding(dp(16), dp(16), dp(16), dp(16));
        TextView startTitle = new TextView(this);
        startTitle.setText("设置完成后");
        startTitle.setTextSize(17);
        startTitle.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        startTitle.setTextColor(getColor(R.color.ink));
        startBox.addView(startTitle);
        TextView startBody = new TextView(this);
        startBody.setText("到“配置”选好通道和观演人，再回首页点“一键开始”。第一次建议先关闭“自动提交订单”练习一遍；确认流程无误后再开启自动提交。不会自动付款。");
        startBody.setTextSize(14);
        startBody.setTextColor(getColor(R.color.ink_muted));
        startBody.setLineSpacing(dp(3), 1f);
        startBody.setPadding(0, dp(6), 0, dp(10));
        startBox.addView(startBody);
        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        MaterialButton toConfig = new MaterialButton(this);
        toConfig.setAllCaps(false);
        toConfig.setText("去配置");
        toConfig.setOnClickListener(v -> openMain(1));
        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        buttons.addView(toConfig, lp1);
        MaterialButton toHome = new MaterialButton(this);
        toHome.setAllCaps(false);
        toHome.setText("去首页开始");
        toHome.setOnClickListener(v -> openMain(0));
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp2.setMargins(dp(10), 0, 0, 0);
        buttons.addView(toHome, lp2);
        startBox.addView(buttons);
        cStartAdd(startCard, startBox);
        root.addView(startCard);

        setContentView(scroll);
    }

    private void cStartAdd(MaterialCardView c, View box) { c.addView(box); }

    private void openMain(int page) {
        Intent i = new Intent(this, MainActivity.class);
        i.putExtra("open_page", page);
        i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(i);
        finish();
    }

    private MaterialCardView card() {
        MaterialCardView c = new MaterialCardView(this);
        c.setCardBackgroundColor(Color.WHITE);
        c.setRadius(dp(18));
        c.setStrokeColor(Color.parseColor("#E1E8E6"));
        c.setStrokeWidth(dp(1));
        c.setCardElevation(dp(1.5f));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(6), 0, dp(6));
        c.setLayoutParams(lp);
        return c;
    }

    private String actionLabel(int step) {
        switch (step) {
            case 0: return "打开 Shizuku";
            case 1: return "打开开发者选项";
            case 2: return "请求授权";
            case 3: return "打开无障碍设置";
            case 4: return "打开通知设置";
            case 5: return "打开电池优化设置";
            default: return "打开闹钟权限";
        }
    }

    private void handleAction(int step) {
        switch (step) {
            case 0: openShizuku(); break;
            case 1: openSettings(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS), "无法打开开发者选项"); break;
            case 2:
                if (!ShizukuBridge.isAvailable()) toast("Shizuku 还没运行，请先打开 Shizuku 并启动它");
                else if (ShizukuBridge.hasPermission()) toast("已经授权过了");
                else ShizukuBridge.ensurePermission();
                break;
            case 3: openSettings(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS), "无法打开无障碍设置"); break;
            case 4: openNotificationSettings(); break;
            case 5: openBatterySettings(); break;
            default: openExactAlarmSettings(); break;
        }
    }

    private void openShizuku() {
        Intent launch = getPackageManager().getLaunchIntentForPackage("moe.shizuku.privileged.api");
        if (launch == null) {
            toast("还没安装 Shizuku，请先安装交付包里的 Shizuku-v13.6.0.apk");
            return;
        }
        try { startActivity(launch); } catch (Exception e) { toast("无法打开 Shizuku"); }
    }

    private void openNotificationSettings() {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1001);
            return;
        }
        try {
            Intent intent;
            if (Build.VERSION.SDK_INT >= 26) {
                intent = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
                intent.putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
            } else {
                intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()));
            }
            startActivity(intent);
        } catch (Exception e) {
            openSettings(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())), "无法打开通知设置");
        }
    }

    private void openBatterySettings() {
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            if (pm != null && pm.isIgnoringBatteryOptimizations(getPackageName())) {
                openSettings(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS), "无法打开电池优化设置");
                return;
            }
            try {
                startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName())));
            } catch (Exception e) {
                openSettings(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS), "无法打开电池优化设置");
            }
        } catch (Exception e) { toast("无法打开电池优化设置"); }
    }

    private void openExactAlarmSettings() {
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                startActivity(new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + getPackageName())));
            } catch (Exception e) {
                openSettings(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())), "无法打开闹钟权限设置");
            }
        } else {
            toast("这个系统版本不需要设置闹钟权限");
        }
    }

    private void openSettings(Intent intent, String error) {
        try { startActivity(intent); } catch (Exception e) { toast(error); }
    }

    private void toast(String msg) { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show(); }

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    @Override protected void onResume() {
        super.onResume();
        refreshStatus();
    }

    private void refreshStatus() {
        boolean shizukuRunning = ShizukuBridge.isAvailable();
        boolean shizukuGranted = ShizukuBridge.hasPermission();
        boolean adb = false;
        try { adb = Settings.Global.getInt(getContentResolver(), Settings.Global.ADB_ENABLED, 0) == 1; } catch (Exception ignored) {}
        boolean accessibility = AppAutomationCoordinator.isAccessibilityEnabled(this);
        boolean notification = NotificationManagerCompat.from(this).areNotificationsEnabled();
        boolean battery = false, exact = Build.VERSION.SDK_INT < 31;
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            battery = pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
        } catch (Exception ignored) {}
        try { exact = AlarmScheduler.canScheduleExact(this); } catch (Exception ignored) {}
        boolean[] done = {shizukuRunning, adb, shizukuGranted, accessibility, notification, battery, exact};
        String[] labels = {
                shizukuRunning ? "已完成" : "待完成",
                adb ? "已开启" : "未开启",
                shizukuGranted ? "已授权" : (shizukuRunning ? "待授权" : "等待 Shizuku"),
                accessibility ? "已开启" : "未开启",
                notification ? "已开启" : "未开启",
                battery ? "已忽略" : "未忽略",
                exact ? "已允许" : "未允许"
        };
        int count = 0;
        for (int i = 0; i < done.length; i++) {
            if (done[i]) count++;
            statusViews[i].setText(labels[i]);
            statusViews[i].setTextColor(done[i] ? getColor(R.color.success_green) : getColor(R.color.brand_amber));
        }
        if (count == done.length) {
            tvSummary.setText("已完成 " + count + " / " + done.length + " 项，都准备好了，可以开始抢票。");
        } else {
            tvSummary.setText("已完成 " + count + " / " + done.length + " 项，按顺序完成下面的设置。");
        }
    }
}
