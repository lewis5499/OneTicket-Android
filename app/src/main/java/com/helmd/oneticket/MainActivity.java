package com.helmd.oneticket;

import android.Manifest;
import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.MotionEvent;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;

import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.textfield.TextInputLayout;
import com.helmd.oneticket.automation.AppAutomationCoordinator;
import com.helmd.oneticket.automation.DamaiAccessibilityService;
import com.helmd.oneticket.core.RunPlan;
import com.helmd.oneticket.core.BiliSignals;
import com.helmd.oneticket.core.Catalog;
import com.helmd.oneticket.core.ClockSync;
import com.helmd.oneticket.core.ConfigStore;
import com.helmd.oneticket.core.CredentialVault;
import com.helmd.oneticket.core.FailureAdvisor;
import com.helmd.oneticket.core.JsonExt;
import com.helmd.oneticket.core.Outcome;
import com.helmd.oneticket.core.PreferenceClassifier;
import com.helmd.oneticket.core.SelfTest;
import com.helmd.oneticket.core.SubmissionGuard;
import com.helmd.oneticket.core.TaskConfig;
import com.helmd.oneticket.core.TaskListener;
import com.helmd.oneticket.core.TaskRepository;
import com.helmd.oneticket.core.TaskSnapshot;
import com.helmd.oneticket.core.TaskValidator;
import com.helmd.oneticket.core.TicketException;
import com.helmd.oneticket.net.BilibiliClient;
import com.helmd.oneticket.net.CatalogService;
import com.helmd.oneticket.net.DamaiClient;
import com.helmd.oneticket.service.TicketTaskService;
import com.helmd.oneticket.util.AlarmScheduler;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity {
    private static final String TZ = "Asia/Shanghai";
    private static final String[] PREF_MODES = {"auto", "saver", "middle", "close", "manual"};
    private static final String[] PREF_LABELS = {"自动判断", "价格从低到高", "中间价优先", "价格从高到低", "按填写的顺序"};
    private static final String[] INTENSITY_LABELS = {"默认（平衡）", "稳妥（少重试）", "极速（多尝试）"};
    private static final int[] INTENSITY_ATTEMPTS = {60, 20, 100};
    private static final int[] INTENSITY_INTERVAL_MS = {300, 1000, 300};

    private TaskConfig config = new TaskConfig();
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final TaskListener repoListener = new TaskListener() {
        @Override public void onSnapshot(TaskSnapshot snapshot) { main.post(() -> { if (!isActivityGone()) renderSnapshot(snapshot); }); }
        @Override public void onLog(String level, String message) { main.post(() -> { if (!isActivityGone()) renderLogs(); }); }
    };

    private String currentPlatform = "damai_app";
    private String currentMode = "purchase";
    private boolean bindingUi = false;
    private long suppressSpinnerUntil = 0;
    private boolean screenSelectionReady = false;

    private Catalog.Project catalog;
    private List<Catalog.Screen> screens = new ArrayList<>();
    private List<Catalog.Ticket> tickets = new ArrayList<>();
    private List<JSONObject> buyers = new ArrayList<>();
    private final Set<String> selectedBuyerIds = new LinkedHashSet<>();
    private List<JSONObject> addresses = new ArrayList<>();

    private BottomNavigationView bottomNav;
    private View pageHome, pageConfig, pageHelp, pageTools;
    private MaterialCardView cardDiagnosis, cardPending;
    private TextView tvHeroStatus, tvHeroMessage, tvProgressText, tvDiagnosisTitle, tvDiagnosisHeadline, tvDiagnosisDetail;
    private TextView tvLogAnalysis, tvSummaryTitle, tvSummaryDetail, tvHomeLogs, tvFullLogs;
    private ProgressBar progressTask;
    private MaterialButton btnStart, btnStop, btnLoadProject, btnLoadBuyers, btnPickTime, btnPickMonitorEnd, btnSaveConfig;
    private MaterialButton btnSyncNow, btnAccessibility, btnOpenDamai, btnNotification, btnExactAlarm, btnBattery, btnAppSettings;
    private MaterialButton btnOpenOrders, btnAckPending, btnSelfTest, btnCopyLogs, btnClearLogs;
    private MaterialButtonToggleGroup toggleMode;
    private ChipGroup chipGroupPlatform;
    private View modeRow, credentialSection, apiTargetSection, appTargetSection, buyerSection, strategyCard;
    private View scheduleRow, purchaseAdvancedRow, monitorAdvancedSection, monitorEndRow;
    private TextInputLayout tilCredential;
    private EditText etAppEvent, etAppDay, etAppBudget, etAppCount;
    private EditText etCredential, etProject, etAppViewers, etAppPriceIndex, etAppPriceText, etAppDateText;
    private EditText etContactName, etContactPhone, etCount, etBudget, etPreference, etPriceOrder;
    private EditText etMaxAttempts, etIntervalMs, etStartTime, etMonitorInterval, etMonitorMax, etMonitorEndTime;
    private MaterialSwitch switchSchedule, switchAutoSubmit, switchMonitorEnd;
    private MaterialSwitch switchAutoPick;
    private Spinner spinnerScreen, spinnerTicket, spinnerAddress, spinnerPreferenceMode;
    private Spinner spinnerIntensity;
    private TextView tvLoadStatus, tvTicketInfo, tvBuyers, tvInferred, tvSaveStatus;
    private TextView tvClockInfo, tvCompatInfo, tvGuardInfo, tvSelfTest, tvToolsLogAnalysis, tvTimingTitle, tvIntensityLabel;
    private ArrayAdapter<String> screenAdapter, ticketAdapter, addressAdapter, prefAdapter, intensityAdapter;

    private File guardDir() {
        return new File(getFilesDir(), "order_guard");
    }

    private boolean isActivityGone() {
        return isFinishing() || isDestroyed();
    }

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        bindViews();
        setupSpinners();
        setupListeners();
        config = ConfigStore.load(this);
        currentPlatform = normalizePlatform(config.platform);
        currentMode = "monitor".equals(config.mode) ? "monitor" : "purchase";
        if (!"bilibili".equals(currentPlatform)) {
            currentMode = "damai_app".equals(currentPlatform) ? "purchase" : "monitor";
        }
        applyConfigToUi();
        TaskRepository.INSTANCE.addListener(repoListener);
        renderSnapshot(TaskRepository.INSTANCE.current());
        renderLogs();
        showPage(getIntent().getIntExtra("open_page", 0));
        refreshTools();
        try {
            android.content.SharedPreferences uiPrefs = getSharedPreferences("oneticket_ui", MODE_PRIVATE);
            if (!uiPrefs.getBoolean("tutorial_seen", false)) {
                uiPrefs.edit().putBoolean("tutorial_seen", true).apply();
                startActivity(new Intent(this, TutorialActivity.class));
            }
        } catch (Exception ignored) {}
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent != null) showPage(intent.getIntExtra("open_page", 0));
    }

    private String normalizePlatform(String p) {
        if ("damai_app".equals(p) || "bilibili".equals(p) || "dm".equals(p) || "maoyan".equals(p)
                || "fenwandao".equals(p) || "piaoxingqiu".equals(p)) return p;
        return "damai_app";
    }

    private <T extends View> T f(int id) { return findViewById(id); }

    private void bindViews() {
        bottomNav = f(R.id.bottomNav);
        pageHome = f(R.id.page_home); pageConfig = f(R.id.page_config); pageHelp = f(R.id.page_help); pageTools = f(R.id.page_tools);
        cardDiagnosis = f(R.id.cardDiagnosis); cardPending = f(R.id.cardPending);
        tvHeroStatus = f(R.id.tvHeroStatus); tvHeroMessage = f(R.id.tvHeroMessage); tvProgressText = f(R.id.tvProgressText);
        tvDiagnosisTitle = f(R.id.tvDiagnosisTitle); tvDiagnosisHeadline = f(R.id.tvDiagnosisHeadline);
        tvDiagnosisDetail = f(R.id.tvDiagnosisDetail); tvLogAnalysis = f(R.id.tvLogAnalysis);
        tvSummaryTitle = f(R.id.tvSummaryTitle); tvSummaryDetail = f(R.id.tvSummaryDetail);
        tvHomeLogs = f(R.id.tvHomeLogs); tvFullLogs = f(R.id.tvFullLogs);
        progressTask = f(R.id.progressTask);
        btnStart = f(R.id.btnStart); btnStop = f(R.id.btnStop);
        btnLoadProject = f(R.id.btnLoadProject); btnLoadBuyers = f(R.id.btnLoadBuyers);
        btnPickTime = f(R.id.btnPickTime); btnPickMonitorEnd = f(R.id.btnPickMonitorEnd); btnSaveConfig = f(R.id.btnSaveConfig);
        btnSyncNow = f(R.id.btnSyncNow); btnAccessibility = f(R.id.btnAccessibility); btnOpenDamai = f(R.id.btnOpenDamai);
        btnNotification = f(R.id.btnNotification); btnExactAlarm = f(R.id.btnExactAlarm); btnBattery = f(R.id.btnBattery);
        btnAppSettings = f(R.id.btnAppSettings); btnOpenOrders = f(R.id.btnOpenOrders); btnAckPending = f(R.id.btnAckPending);
        btnSelfTest = f(R.id.btnSelfTest); btnCopyLogs = f(R.id.btnCopyLogs); btnClearLogs = f(R.id.btnClearLogs);
        toggleMode = f(R.id.toggleMode); chipGroupPlatform = f(R.id.chipGroupPlatform);
        modeRow = f(R.id.modeRow); credentialSection = f(R.id.credentialSection);
        apiTargetSection = f(R.id.apiTargetSection); appTargetSection = f(R.id.appTargetSection);
        buyerSection = f(R.id.buyerSection); strategyCard = f(R.id.strategyCard);
        scheduleRow = f(R.id.scheduleRow); purchaseAdvancedRow = f(R.id.purchaseAdvancedRow);
        monitorAdvancedSection = f(R.id.monitorAdvancedSection); monitorEndRow = f(R.id.monitorEndRow);
        tilCredential = f(R.id.tilCredential);
        etCredential = f(R.id.etCredential); etProject = f(R.id.etProject);
        etAppEvent = f(R.id.etAppEvent); etAppDay = f(R.id.etAppDay);
        etAppBudget = f(R.id.etAppBudget); etAppCount = f(R.id.etAppCount);
        etAppViewers = f(R.id.etAppViewers); etAppPriceIndex = f(R.id.etAppPriceIndex);
        etAppPriceText = f(R.id.etAppPriceText); etAppDateText = f(R.id.etAppDateText);
        etContactName = f(R.id.etContactName); etContactPhone = f(R.id.etContactPhone);
        etCount = f(R.id.etCount); etBudget = f(R.id.etBudget); etPreference = f(R.id.etPreference); etPriceOrder = f(R.id.etPriceOrder);
        etMaxAttempts = f(R.id.etMaxAttempts); etIntervalMs = f(R.id.etIntervalMs); etStartTime = f(R.id.etStartTime);
        etMonitorInterval = f(R.id.etMonitorInterval); etMonitorMax = f(R.id.etMonitorMax); etMonitorEndTime = f(R.id.etMonitorEndTime);
        switchSchedule = f(R.id.switchSchedule); switchAutoSubmit = f(R.id.switchAutoSubmit); switchMonitorEnd = f(R.id.switchMonitorEnd);
        switchAutoPick = f(R.id.switchAutoPick);
        spinnerScreen = f(R.id.spinnerScreen); spinnerTicket = f(R.id.spinnerTicket);
        spinnerAddress = f(R.id.spinnerAddress); spinnerPreferenceMode = f(R.id.spinnerPreferenceMode);
        spinnerIntensity = f(R.id.spinnerIntensity);
        tvLoadStatus = f(R.id.tvLoadStatus); tvTicketInfo = f(R.id.tvTicketInfo); tvBuyers = f(R.id.tvBuyers);
        tvInferred = f(R.id.tvInferred); tvSaveStatus = f(R.id.tvSaveStatus);
        tvClockInfo = f(R.id.tvClockInfo); tvCompatInfo = f(R.id.tvCompatInfo); tvGuardInfo = f(R.id.tvGuardInfo);
        tvSelfTest = f(R.id.tvSelfTest); tvToolsLogAnalysis = f(R.id.tvToolsLogAnalysis); tvTimingTitle = f(R.id.tvTimingTitle);
        tvIntensityLabel = f(R.id.tvIntensityLabel);
    }

    private void setupSpinners() {
        screenAdapter = simpleAdapter();
        ticketAdapter = simpleAdapter();
        addressAdapter = simpleAdapter();
        prefAdapter = simpleAdapter();
        spinnerScreen.setAdapter(screenAdapter);
        spinnerTicket.setAdapter(ticketAdapter);
        spinnerAddress.setAdapter(addressAdapter);
        prefAdapter.addAll(Arrays.asList(PREF_LABELS));
        spinnerPreferenceMode.setAdapter(prefAdapter);
        intensityAdapter = simpleAdapter();
        intensityAdapter.addAll(Arrays.asList(INTENSITY_LABELS));
        spinnerIntensity.setAdapter(intensityAdapter);
        screenAdapter.add("查询后选择场次"); screenAdapter.notifyDataSetChanged();
        ticketAdapter.add("查询后选择票档"); ticketAdapter.notifyDataSetChanged();
        addressAdapter.add("不需要（电子票）"); addressAdapter.notifyDataSetChanged();
    }

    private ArrayAdapter<String> simpleAdapter() {
        ArrayAdapter<String> a = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, new ArrayList<String>());
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        return a;
    }

    private void setupListeners() {
        bottomNav.setOnItemSelectedListener(item -> {
            int id = item.getItemId();
            if (id == R.id.nav_home) showPage(0);
            else if (id == R.id.nav_config) showPage(1);
            else if (id == R.id.nav_help) showPage(2);
            else if (id == R.id.nav_tools) showPage(3);
            return true;
        });
        f(R.id.tvGoConfig).setOnClickListener(v -> bottomNav.setSelectedItemId(R.id.nav_config));
        f(R.id.tvHomeCopyLogs).setOnClickListener(v -> copyLogs());
        f(R.id.btnOpenTutorial).setOnClickListener(v -> startActivity(new Intent(this, TutorialActivity.class)));

        chipGroupPlatform.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (bindingUi || checkedIds.isEmpty()) return;
            int id = checkedIds.get(0);
            String p = "damai_app", m = "purchase";
            if (id == R.id.chipBiliDm) { p = "bilibili"; m = "purchase"; }
            else if (id == R.id.chipDmMonitor) { p = "dm"; m = "monitor"; }
            else if (id == R.id.chipMaoyan) { p = "maoyan"; m = "monitor"; }
            else if (id == R.id.chipFenwandao) { p = "fenwandao"; m = "monitor"; }
            else if (id == R.id.chipPxq) { p = "piaoxingqiu"; m = "monitor"; }
            switchPlatform(p, m);
        });
        toggleMode.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked || bindingUi || !"bilibili".equals(currentPlatform)) return;
            currentMode = checkedId == R.id.btnModeMonitor ? "monitor" : "purchase";
            updateFormVisibility();
            updateSummary();
        });
        switchSchedule.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (bindingUi) return;
            scheduleRow.setVisibility(isChecked ? View.VISIBLE : View.GONE);
            if (isChecked && etStartTime.getText().toString().trim().isEmpty()) {
                etStartTime.setText(formatBeijing((System.currentTimeMillis() / 60_000L + 5) * 60_000L));
            }
            updateSummaryFromUiQuietly();
        });
        switchMonitorEnd.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (bindingUi) return;
            monitorEndRow.setVisibility(isChecked ? View.VISIBLE : View.GONE);
            if (isChecked && etMonitorEndTime.getText().toString().trim().isEmpty()) {
                etMonitorEndTime.setText(formatBeijing(System.currentTimeMillis() + 30 * 60_000L));
            }
        });
        switchAutoSubmit.setOnCheckedChangeListener((buttonView, isChecked) -> { if (!bindingUi) updateSummaryFromUiQuietly(); });
        switchAutoPick.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (bindingUi) return;
            etAppPriceIndex.setEnabled(!isChecked);
            updateSummaryFromUiQuietly();
        });
        spinnerIntensity.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (bindingUi) return;
                int idx = Math.max(0, Math.min(position, INTENSITY_ATTEMPTS.length - 1));
                etMaxAttempts.setText(String.valueOf(INTENSITY_ATTEMPTS[idx]));
                etIntervalMs.setText(String.valueOf(INTENSITY_INTERVAL_MS[idx]));
                updateSummaryFromUiQuietly();
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });

        btnStart.setOnClickListener(v -> startTaskFromUi());
        btnStop.setOnClickListener(v -> stopTask());
        btnLoadProject.setOnClickListener(v -> loadProjectFromUi());
        btnLoadBuyers.setOnClickListener(v -> loadBuyersFromUi());
        btnPickTime.setOnClickListener(v -> pickDateTime(etStartTime));
        btnPickMonitorEnd.setOnClickListener(v -> pickDateTime(etMonitorEndTime));
        btnSaveConfig.setOnClickListener(v -> { if (saveConfig(true)) refreshTools(); });

        spinnerScreen.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (bindingUi || SystemClock.uptimeMillis() < suppressSpinnerUntil || !screenSelectionReady) return;
                selectScreen(position, false);
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
        spinnerTicket.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (bindingUi || SystemClock.uptimeMillis() < suppressSpinnerUntil || catalog == null) return;
                applySelectedTicket(position, true);
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
        spinnerAddress.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (bindingUi || SystemClock.uptimeMillis() < suppressSpinnerUntil || addresses.isEmpty()) return;
                applyAddressSelection(position, true);
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
        spinnerPreferenceMode.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (!bindingUi) updateInferredLabel();
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
        etPreference.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) { if (!bindingUi) updateInferredLabel(); }
        });
        etPriceOrder.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) { if (!bindingUi) updateInferredLabel(); }
        });

        btnSyncNow.setOnClickListener(v -> syncClockNow());
        btnAccessibility.setOnClickListener(v -> openSettings(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS), "无法打开无障碍设置"));
        btnOpenDamai.setOnClickListener(v -> { if (!AppAutomationCoordinator.launchDamai(this)) toast("没有安装大麦 App", true); });
        btnNotification.setOnClickListener(v -> openNotificationSettings());
        btnExactAlarm.setOnClickListener(v -> openExactAlarmSettings());
        btnBattery.setOnClickListener(v -> openBatterySettings());
        btnAppSettings.setOnClickListener(v -> openSettings(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())), "无法打开应用信息"));
        btnOpenOrders.setOnClickListener(v -> {
            SubmissionGuard.Pending marker = firstPending();
            if (marker != null) openUrl("bilibili".equals(marker.platform) ? BilibiliClient.ORDERS_URL : DamaiClient.ORDERS_URL);
        });
        btnAckPending.setOnClickListener(v -> acknowledgePendingOrder());
        btnSelfTest.setOnClickListener(v -> runSelfTest());
        btnCopyLogs.setOnClickListener(v -> copyLogs());
        btnClearLogs.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle("要清空日志吗？")
                .setMessage("只清除这里的记录，不影响账号、配置和订单。")
                .setPositiveButton("清空", (d, w) -> { TaskRepository.INSTANCE.clearLogs(); renderLogs(); })
                .setNegativeButton("取消", null).show());
    }

    @Override protected void onResume() {
        super.onResume();
        updateSummary();
        BiliSignals.onVisibilityChange();
        refreshTools();
    }

    @Override public boolean dispatchTouchEvent(MotionEvent ev) {
        if (ev != null && ev.getActionMasked() == MotionEvent.ACTION_DOWN) BiliSignals.onTouch();
        return super.dispatchTouchEvent(ev);
    }

    @Override protected void onPause() {
        super.onPause();
        persistQuietly();
    }

    @Override protected void onDestroy() {
        TaskRepository.INSTANCE.removeListener(repoListener);
        io.shutdownNow();
        super.onDestroy();
    }

    // ------------------------------------------------------------------ 页面

    private void showPage(int index) {
        pageHome.setVisibility(index == 0 ? View.VISIBLE : View.GONE);
        pageConfig.setVisibility(index == 1 ? View.VISIBLE : View.GONE);
        pageHelp.setVisibility(index == 2 ? View.VISIBLE : View.GONE);
        pageTools.setVisibility(index == 3 ? View.VISIBLE : View.GONE);
        if (index == 0) updateSummaryFromUiQuietly();
        if (index == 1) updateSummaryFromUiQuietly();
        if (index == 3) refreshTools();
    }

    // ------------------------------------------------------------------ 配置绑定

    private void applyConfigToUi() {
        bindingUi = true;
        suppressSpinnerUntil = SystemClock.uptimeMillis() + 700;
        try {
            int chip = R.id.chipDamaiApp;
            if ("bilibili".equals(currentPlatform)) chip = R.id.chipBiliDm;
            else if ("dm".equals(currentPlatform)) chip = R.id.chipDmMonitor;
            else if ("maoyan".equals(currentPlatform)) chip = R.id.chipMaoyan;
            else if ("fenwandao".equals(currentPlatform)) chip = R.id.chipFenwandao;
            else if ("piaoxingqiu".equals(currentPlatform)) chip = R.id.chipPxq;
            chipGroupPlatform.check(chip);
            if ("monitor".equals(currentMode)) toggleMode.check(R.id.btnModeMonitor); else toggleMode.check(R.id.btnModePurchase);

            etCredential.setText(CredentialVault.load(this, currentPlatform));
            etProject.setText(JsonExt.firstNonEmpty(config.eventInput, config.projectId));
            etAppEvent.setText(config.appEvent);
            etAppDay.setText(config.appDay);
            etAppBudget.setText(config.appBudgetYuan > 0 ? String.valueOf(config.appBudgetYuan) : "");
            etAppCount.setText("damai_app".equals(config.platform) && config.appViewers.isEmpty() && config.count > 1
                    ? String.valueOf(config.count) : "");
            etAppViewers.setText(config.appViewers);
            switchAutoPick.setChecked(config.appAutoPick);
            etAppPriceIndex.setEnabled(!config.appAutoPick);
            etAppPriceIndex.setText(String.valueOf(config.appPriceIndex));
            etAppPriceText.setText(config.appPriceText);
            etAppDateText.setText(config.appDateText);
            etContactName.setText(config.contactName);
            etContactPhone.setText(config.contactPhone);
            etCount.setText(String.valueOf(config.count > 0 ? config.count : 1));
            etBudget.setText(config.budgetYuan > 0 ? String.valueOf(config.budgetYuan) : "");
            etPreference.setText(config.preferenceText);
            etPriceOrder.setText(config.priceOrder);
            etMaxAttempts.setText(String.valueOf(config.maxAttempts));
            etIntervalMs.setText(String.valueOf(config.intervalMs));
            etStartTime.setText(config.startAt > 0 ? formatBeijing(config.startAt) : "");
            etMonitorInterval.setText(String.valueOf(config.monitorIntervalSec));
            etMonitorMax.setText(String.valueOf(config.monitorMaxAttempts));
            etMonitorEndTime.setText(config.monitorEndAt > 0 ? formatBeijing(config.monitorEndAt) : "");
            switchSchedule.setChecked(config.startAt > 0);
            switchMonitorEnd.setChecked(config.monitorEndAt > 0);
            switchAutoSubmit.setChecked(config.autoSubmit);
            int intensity = 0;
            for (int i = 0; i < INTENSITY_ATTEMPTS.length; i++) {
                if (config.maxAttempts == INTENSITY_ATTEMPTS[i] && config.intervalMs == INTENSITY_INTERVAL_MS[i]) { intensity = i; break; }
            }
            spinnerIntensity.setSelection(intensity, false);
            scheduleRow.setVisibility(config.startAt > 0 ? View.VISIBLE : View.GONE);
            monitorEndRow.setVisibility(config.monitorEndAt > 0 ? View.VISIBLE : View.GONE);
            int prefIdx = Arrays.asList(PREF_MODES).indexOf(config.preferenceMode);
            spinnerPreferenceMode.setSelection(prefIdx < 0 ? 0 : prefIdx, false);
            selectedBuyerIds.clear();
            JSONArray arr = JsonExt.parseArray(config.buyers);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null) selectedBuyerIds.add(JsonExt.str(o, "id", "maskedIdentityNo"));
            }
            tvBuyers.setText(config.buyerDisplay != null && !config.buyerDisplay.isEmpty()
                    ? getString(R.string.selected, config.buyerDisplay).replace("、", "、") : "还没选择观演人");
            tvSaveStatus.setVisibility(View.GONE);
            tvLoadStatus.setVisibility(View.GONE);
            tvTicketInfo.setText("");
            if (!"damai_app".equals(currentPlatform) && !config.projectId.isEmpty()) {
                tvLoadStatus.setVisibility(View.VISIBLE);
                tvLoadStatus.setText(getString(R.string.last_query, JsonExt.firstNonEmpty(config.projectName, config.projectId)));
            }
            tvInferred.setVisibility(View.GONE);
        } finally {
            bindingUi = false;
        }
        updateFormVisibility();
        updateSummary();
    }

    private void switchPlatform(String platform, String mode) {
        persistQuietly();
        currentPlatform = platform;
        currentMode = mode;
        catalog = null; screens = new ArrayList<>(); tickets = new ArrayList<>();
        buyers = new ArrayList<>(); addresses = new ArrayList<>(); selectedBuyerIds.clear();
        screenSelectionReady = false;
        suppressSpinnerUntil = SystemClock.uptimeMillis() + 300;
        screenAdapter.clear(); screenAdapter.notifyDataSetChanged();
        ticketAdapter.clear(); ticketAdapter.notifyDataSetChanged();
        addressAdapter.clear(); addressAdapter.notifyDataSetChanged();
        config.autoSubmit = false;
        bindingUi = true;
        switchAutoSubmit.setChecked(false);
        config.platform = platform;
        config.mode = mode;
        config.eventInput = "";
        config.projectId = ""; config.projectName = ""; config.venue = "";
        config.screenId = ""; config.screenName = ""; config.skuId = ""; config.skuName = "";
        config.priceCents = 0; config.feeCents = 0; config.limit = 20; config.signKey = ""; config.date = "";
        config.requiresDelivery = false; config.deliverInfo = "{}";
        config.buyers = "[]"; config.buyerDisplay = "";
        config.contactName = ""; config.contactPhone = "";
        bindingUi = true;
        try {
            etProject.setText("");
            etContactName.setText(""); etContactPhone.setText("");
            tvBuyers.setText("还没选择观演人");
            tvTicketInfo.setText("");
            tvLoadStatus.setVisibility(View.GONE);
            tvSaveStatus.setVisibility(View.GONE);
            if ("bilibili".equals(platform)) toggleMode.check("monitor".equals(mode) ? R.id.btnModeMonitor : R.id.btnModePurchase);
            etCredential.setText(CredentialVault.load(this, platform));
        } finally {
            bindingUi = false;
        }
        updateFormVisibility();
        updateSummary();
        ConfigStore.save(this, config);
    }

    private void updateFormVisibility() {
        boolean app = "damai_app".equals(currentPlatform);
        boolean bili = "bilibili".equals(currentPlatform);
        boolean purchase = "purchase".equals(currentMode);
        modeRow.setVisibility(bili ? View.VISIBLE : View.GONE);
        credentialSection.setVisibility(app ? View.GONE : View.VISIBLE);
        apiTargetSection.setVisibility(app ? View.GONE : View.VISIBLE);
        appTargetSection.setVisibility(app ? View.VISIBLE : View.GONE);
        buyerSection.setVisibility(bili && purchase ? View.VISIBLE : View.GONE);
        strategyCard.setVisibility(app ? View.GONE : View.VISIBLE);
        purchaseAdvancedRow.setVisibility(bili && purchase ? View.VISIBLE : View.GONE);
        tvIntensityLabel.setVisibility(bili && purchase ? View.VISIBLE : View.GONE);
        spinnerIntensity.setVisibility(bili && purchase ? View.VISIBLE : View.GONE);
        monitorAdvancedSection.setVisibility(purchase ? View.GONE : View.VISIBLE);
        switchAutoSubmit.setVisibility(purchase ? View.VISIBLE : View.GONE);
        tilCredential.setHint(TaskConfig.tokenName(currentPlatform));
        updateInferredLabel();
        scheduleRow.setVisibility(switchSchedule.isChecked() ? View.VISIBLE : View.GONE);
        monitorEndRow.setVisibility(switchMonitorEnd.isChecked() ? View.VISIBLE : View.GONE);
    }

    private static String prefLabel(String mode) {
        if ("saver".equals(mode)) return "价格从低到高";
        if ("middle".equals(mode)) return "中间价优先";
        if ("close".equals(mode)) return "价格从高到低";
        if ("manual".equals(mode)) return "按填写的顺序";
        return "自动判断";
    }

    private void updateInferredLabel() {
        if (tvInferred == null) return;
        int pos = spinnerPreferenceMode.getSelectedItemPosition();
        String mode = PREF_MODES[Math.max(0, Math.min(pos, PREF_MODES.length - 1))];
        String text = etPreference.getText().toString().trim();
        if ("auto".equals(mode)) {
            if (text.isEmpty()) { tvInferred.setVisibility(View.GONE); return; }
            PreferenceClassifier.Result r = PreferenceClassifier.classify(text);
            tvInferred.setText(r == null ? "没太看明白，将按价格从低到高。" : "已判断：" + prefLabel(r.mode) + "。");
        } else if ("manual".equals(mode)) {
            if (text.isEmpty() && etPriceOrder.getText().toString().trim().isEmpty()) { tvInferred.setVisibility(View.GONE); return; }
            tvInferred.setText("按填写的票档顺序处理。");
        } else {
            tvInferred.setText(getString(R.string.preference_order, prefLabel(mode)));
        }
        tvInferred.setVisibility(View.VISIBLE);
    }

    private void updateSummaryFromUiQuietly() {
        try { updateSummary(collectConfigFromUi()); }
        catch (Exception ignored) { updateSummary(config); }
    }

    private void updateSummary() { updateSummary(config); }

    private void updateSummary(TaskConfig c) {
        if (c == null) return;
        RunPlan plan = ConfigStore.active();
        if (plan != null && TaskRepository.INSTANCE.current().active()) c = plan.task();
        else plan = null;
        tvSummaryTitle.setText(plan == null ? c.summaryTitle() : getString(R.string.active_title, c.summaryTitle()));
        tvSummaryDetail.setText(c.summaryDetail());
    }

    // ------------------------------------------------------------------ 读取和保存配置

    private TaskConfig collectConfigFromUi() {
        TaskConfig c = TaskConfig.fromJson(config.toJsonString());
        c.platform = currentPlatform;
        c.mode = currentMode;
        c.eventInput = etProject.getText().toString().trim();
        c.appEvent = etAppEvent.getText().toString().trim();
        c.appDay = etAppDay.getText().toString().trim();
        String cap = etAppBudget.getText().toString().trim();
        c.appBudgetYuan = cap.isEmpty() ? 0 : parseLong(cap, -1);
        c.appViewers = etAppViewers.getText().toString().trim();
        c.appAutoPick = switchAutoPick.isChecked();
        c.appPriceIndex = parseInt(etAppPriceIndex.getText().toString(), c.appAutoPick ? 0 : -1);
        c.appPriceText = etAppPriceText.getText().toString().trim();
        c.appDateText = etAppDateText.getText().toString().trim();
        c.contactName = etContactName.getText().toString().trim();
        c.contactPhone = etContactPhone.getText().toString().trim();
        if ("damai_app".equals(c.platform)) {
            int n = TaskValidator.appViewers(c.appViewers).size();
            String countText = etAppCount.getText().toString().trim();
            c.count = countText.isEmpty() ? Math.max(1, n) : parseInt(countText, -1);
        } else {
            c.count = parseInt(etCount.getText().toString(), 1);
        }
        c.budgetYuan = parseLong(etBudget.getText().toString(), 0);
        c.preferenceText = etPreference.getText().toString().trim();
        int prefPos = spinnerPreferenceMode.getSelectedItemPosition();
        c.preferenceMode = PREF_MODES[Math.max(0, Math.min(prefPos, PREF_MODES.length - 1))];
        c.priceOrder = etPriceOrder.getText().toString().trim();
        c.maxAttempts = parseInt(etMaxAttempts.getText().toString(), 60);
        c.intervalMs = parseInt(etIntervalMs.getText().toString(), 300);
        c.monitorIntervalSec = parseInt(etMonitorInterval.getText().toString(), 30);
        c.monitorMaxAttempts = parseInt(etMonitorMax.getText().toString(), 0);
        c.autoSubmit = switchAutoSubmit.isChecked();
        c.startAt = switchSchedule.isChecked() ? parseBeijingOrThrow(etStartTime.getText().toString(), "开售时间") : 0;
        c.monitorEndAt = !c.isPurchase() && switchMonitorEnd.isChecked() ? parseBeijingOrThrow(etMonitorEndTime.getText().toString(), "结束时间") : 0;
        return c;
    }

    private boolean saveConfig(boolean showToast) {
        try {
            config = collectConfigFromUi();
            String cred = etCredential.getText().toString().trim();
            if ("damai_app".equals(config.platform)) CredentialVault.clear(this, config.platform);
            else CredentialVault.save(this, config.platform, cred);
            if (!ConfigStore.save(this, config)) throw new IllegalStateException("配置加密保存失败");
            updateSummary();
            if (showToast) {
                String note = "";
                if (config.startAt - ClockSync.nowMs() > RunPlan.LEAD_MS + 1000 && !AlarmScheduler.canScheduleExact(this)) note = "已保存。长时间定时需开启闹钟权限。";
                if (ConfigStore.active() != null) note = "已保存为下次配置，本次任务不变。修改本次任务请先停止并重新开始。";
                tvSaveStatus.setText(note.isEmpty() ? "已保存。" : note);
                tvSaveStatus.setVisibility(View.VISIBLE);
                toast(note.isEmpty() ? "配置已保存" : note, false);
            }
            return true;
        } catch (Exception e) {
            if (showToast) toast(e.getMessage() == null ? "保存失败" : e.getMessage(), true);
            return false;
        }
    }

    private void persistQuietly() {
        try {
            if (bindingUi) return;
            config = collectConfigFromUi();
            ConfigStore.save(this, config);
            updateSummary();
        } catch (Exception ignored) {}
    }

    // ------------------------------------------------------------------ 查询活动与票档

    private void loadProjectFromUi() {
        try { config = collectConfigFromUi(); } catch (Exception e) { toast(e.getMessage(), true); return; }
        if ("damai_app".equals(currentPlatform)) { toast("大麦 App 不需要查询活动", false); return; }
        String raw = etProject.getText().toString().trim();
        final String pid = CatalogService.parseProjectId(currentPlatform, raw);
        if (pid.isEmpty()) { toast("无法识别演出链接或编号，请检查后重试", true); return; }
        final String cred = etCredential.getText().toString().trim();
        if (currentPlatformNeedsCredential() && cred.isEmpty()) { toast("请先填写" + TaskConfig.tokenName(currentPlatform), true); return; }
        if ("dm".equals(currentPlatform) && JsonExt.cookieValue(cred, "_m_h5_tk").isEmpty()) { toast("Cookie 里缺少 _m_h5_tk，请重新复制完整的 Cookie", true); return; }
        if ("bilibili".equals(currentPlatform) && (JsonExt.cookieValue(cred, "SESSDATA").isEmpty() || JsonExt.cookieValue(cred, "bili_jct").isEmpty())) { toast("Cookie 里需要包含 SESSDATA 和 bili_jct", true); return; }
        try { CredentialVault.save(this, currentPlatform, cred); } catch (Exception e) { toast("凭证保存失败：" + message(e), true); return; }
        final String platform = currentPlatform;
        final String mode = currentMode;
        setLoadingState(true, "正在查询…");
        final TaskConfig cfgAtStart = collectQuiet();
        io.execute(() -> {
            try {
                Catalog.Project project = CatalogService.loadProject(platform, pid, cred);
                if (project.screens == null || project.screens.isEmpty()) throw new TicketException(TicketException.Kind.TERMINAL, "没有查到可用场次");
                int idx = chooseInitialScreen(project, mode, cfgAtStart);
                Catalog.Screen selected = project.screens.get(idx);
                if (selected.tickets.isEmpty()) selected.tickets.addAll(CatalogService.loadTickets(platform, pid, selected.id, cred));
                List<JSONObject> bList = null, aList = null;
                String extraError = "";
                if ("bilibili".equals(platform) && "purchase".equals(mode)) {
                    try { bList = toObjectList(new BilibiliClient(cred).getBuyers(Long.parseLong(pid))); }
                    catch (Exception e) { extraError += "观演人没有查到：" + message(e) + "。"; }
                    try { aList = toObjectList(new BilibiliClient(cred).getAddresses()); }
                    catch (Exception e) { extraError += "收货地址没有查到：" + message(e) + "。"; }
                }
                final Catalog.Project fp = project;
                final int fi = idx;
                final List<JSONObject> fb = bList, fa = aList;
                final String fe = extraError;
                postUi(() -> applyCatalogLoaded(platform, mode, pid, fp, fi, fb, fa, fe));
            } catch (Exception e) {
                final String msg = message(e);
                postUi(() -> {
                    setLoadingState(false, "查询失败");
                    TaskRepository.INSTANCE.log("ERROR", "查询失败：" + msg);
                    toast("查询失败：" + msg, true);
                });
            }
        });
    }

    private boolean currentPlatformNeedsCredential() {
        if ("piaoxingqiu".equals(currentPlatform)) return false;
        return !"damai_app".equals(currentPlatform);
    }

    private TaskConfig collectQuiet() {
        try { return collectConfigFromUi(); } catch (Exception e) { return config; }
    }

    private int chooseInitialScreen(Catalog.Project project, String mode, TaskConfig cfg) {
        int wanted = -1;
        try {
            List<Integer> order = com.helmd.oneticket.core.Planner.parsePriority(cfg.screenOrder);
            if (!order.isEmpty()) wanted = order.get(0) - 1;
        } catch (Exception ignored) {}
        if (wanted >= 0 && wanted < project.screens.size() && ("monitor".equals(mode) || !project.screens.get(wanted).disabled)) return wanted;
        if ("purchase".equals(mode)) {
            for (int i = 0; i < project.screens.size(); i++) if (!project.screens.get(i).disabled) return i;
        }
        return 0;
    }

    private void applyCatalogLoaded(String platform, String mode, String pid, Catalog.Project project, int screenIdx,
                                    List<JSONObject> loadedBuyers, List<JSONObject> loadedAddresses, String extraError) {
        if (!platform.equals(currentPlatform) || !mode.equals(currentMode)) return;
        catalog = project;
        screens = new ArrayList<>(project.screens);
        config.projectId = pid;
        config.projectName = project.name;
        config.venue = project.venue == null ? "" : project.venue;
        config.date = project.dates == null || project.dates.isEmpty() ? "" : project.dates.get(0);
        catalog.requiresDelivery = project.requiresDelivery;
        if (loadedBuyers != null) buyers = loadedBuyers;
        if (loadedAddresses != null) addresses = loadedAddresses;
        if ("bilibili".equals(platform) && "purchase".equals(mode)) {
            Set<String> valid = new LinkedHashSet<>();
            for (JSONObject b : buyers) valid.add(JsonExt.str(b, "id"));
            selectedBuyerIds.retainAll(valid);
            if (selectedBuyerIds.isEmpty() || selectedBuyerIds.size() != config.count) {
                selectedBuyerIds.clear();
                for (int i = 0; i < buyers.size() && selectedBuyerIds.size() < config.count; i++) selectedBuyerIds.add(JsonExt.str(buyers.get(i), "id"));
            }
            persistSelectedBuyers(false);
        }
        List<String> labels = new ArrayList<>();
        for (Catalog.Screen s : screens) labels.add(s.toString());
        screenSelectionReady = false;
        setSpinnerItems(spinnerScreen, screenAdapter, labels, screenIdx);
        screenSelectionReady = true;
        selectScreen(screenIdx, true);
        String status = "已查到：" + project.name + "（" + screens.size() + " 个场次）";
        if (extraError != null && !extraError.isEmpty()) status += "\n" + extraError;
        setLoadingState(false, status);
        tvLoadStatus.setVisibility(View.VISIBLE);
        updateBuyerViews();
        saveConfig(false);
        tvSaveStatus.setVisibility(View.GONE);
        TaskRepository.INSTANCE.log("SYSTEM", "已查询：" + project.name + "，共 " + screens.size() + " 个场次");
    }

    private void selectScreen(int position, boolean fromLoad) {
        if (catalog == null || position < 0 || position >= screens.size()) return;
        Catalog.Screen s = screens.get(position);
        config.screenId = s.id;
        config.screenName = s.name;
        config.skuId = "";
        config.skuName = "";
        config.priceCents = 0;
        config.signKey = "";
        config.feeCents = s.deliveryFeeCents;
        config.requiresDelivery = catalog.requiresDelivery || s.deliveryFeeCents > 0;
        tickets = new ArrayList<>(s.tickets);
        if (tickets.isEmpty() && !fromLoad) {
            final String platform = currentPlatform;
            final String pid = config.projectId;
            final String cred = etCredential.getText().toString().trim();
            final String sid = s.id;
            final int pos = position;
            setLoadingState(true, "正在查询票档…");
            suppressSpinnerUntil = SystemClock.uptimeMillis() + 300;
            ticketAdapter.clear();
            ticketAdapter.add("正在查询票档…");
            ticketAdapter.notifyDataSetChanged();
            applySelectedTicket(-1, false);
            tvTicketInfo.setText("正在查询票档…");
            io.execute(() -> {
                try {
                    List<Catalog.Ticket> loaded = CatalogService.loadTickets(platform, pid, sid, cred);
                    s.tickets.addAll(loaded);
                    postUi(() -> {
                        if (!platform.equals(currentPlatform) || catalog == null || pos >= screens.size()) return;
                        if (screens.get(pos).id.equals(sid)) {
                            tickets = new ArrayList<>(loaded);
                            populateTicketSpinnerAndRecommend();
                            setLoadingState(false, "已更新：" + catalog.name + " · " + s.name);
                            tvLoadStatus.setVisibility(View.VISIBLE);
                        }
                        updateBuyerViews();
                        saveConfig(false);
                        tvSaveStatus.setVisibility(View.GONE);
                    });
                } catch (Exception e) {
                    final String msg = message(e);
                    postUi(() -> { setLoadingState(false, "票档查询失败"); tvTicketInfo.setText("票档查询失败，请重试。"); toast("票档查询失败：" + msg, true); });
                }
            });
        } else {
            populateTicketSpinnerAndRecommend();
        }
        updateBuyerViews();
    }

    private void populateTicketSpinnerAndRecommend() {
        List<String> labels = new ArrayList<>();
        for (Catalog.Ticket t : tickets) labels.add(t.toString());
        int rec = CatalogService.recommendTicketIndex(tickets, config, "monitor".equals(currentMode));
        setSpinnerItems(spinnerTicket, ticketAdapter, labels, rec);
        applySelectedTicket(rec, false);
        if (tickets.isEmpty()) tvTicketInfo.setText("这个场次没有可选的票档。");
    }

    private void applySelectedTicket(int position, boolean save) {
        if (position < 0 || position >= tickets.size()) {
            config.skuId = ""; config.skuName = ""; config.priceCents = 0; config.signKey = "";
            tvTicketInfo.setText("");
            return;
        }
        Catalog.Ticket t = tickets.get(position);
        config.skuId = t.id;
        config.skuName = t.name;
        config.priceCents = t.priceCents;
        config.limit = t.limit > 0 ? t.limit : 20;
        config.signKey = t.signKey == null ? "" : t.signKey;
        StringBuilder sb = new StringBuilder();
        sb.append(t.priceText()).append(" · 限购 ").append(config.limit).append(" 张");
        if (t.disabled && t.disabledReason != null && !t.disabledReason.isEmpty()) sb.append(" · ").append(t.disabledReason);
        else if ("monitor".equals(currentMode) && t.disabled) sb.append(" · 售罄也能选");
        if (t.saleStartMs > 0) sb.append(" · 开售 ").append(shortDateTime(t.saleStartMs));
        if (config.requiresDelivery) sb.append(" · 需要收货地址");
        tvTicketInfo.setText(sb.toString());
        if (save) { updateSummary(); saveConfig(false); tvSaveStatus.setVisibility(View.GONE); }
    }

    private void setSpinnerItems(Spinner spinner, ArrayAdapter<String> adapter, List<String> labels, int selection) {
        suppressSpinnerUntil = SystemClock.uptimeMillis() + 350;
        adapter.clear();
        adapter.addAll(labels);
        adapter.notifyDataSetChanged();
        if (!labels.isEmpty()) spinner.setSelection(Math.max(0, Math.min(selection, labels.size() - 1)), false);
    }

    // ------------------------------------------------------------------ 观演人与地址

    private void loadBuyersFromUi() {
        if (!"bilibili".equals(currentPlatform) || catalog == null) { toast("请先查询哔哩哔哩的演出", true); return; }
        final String cred = etCredential.getText().toString().trim();
        final String pid = config.projectId;
        final String mode = currentMode;
        setLoadingState(true, "正在查询观演人和地址…");
        io.execute(() -> {
            try {
                BilibiliClient client = new BilibiliClient(cred);
                List<JSONObject> b = toObjectList(client.getBuyers(Long.parseLong(pid)));
                List<JSONObject> a = new ArrayList<>();
                try { a = toObjectList(client.getAddresses()); } catch (Exception ignored) {}
                final List<JSONObject> fb = b, fa = a;
                postUi(() -> {
                    if (!"bilibili".equals(currentPlatform) || !mode.equals(currentMode)) return;
                    buyers = fb; addresses = fa;
                    selectedBuyerIds.clear();
                    for (int i = 0; i < buyers.size() && selectedBuyerIds.size() < config.count; i++) selectedBuyerIds.add(JsonExt.str(buyers.get(i), "id"));
                    updateBuyerViews();
                    setLoadingState(false, "已查到 " + buyers.size() + " 位观演人");
                    tvLoadStatus.setVisibility(View.VISIBLE);
                    showBuyerDialog();
                });
            } catch (Exception e) {
                final String msg = message(e);
                postUi(() -> { setLoadingState(false, "查询失败"); toast("观演人查询失败：" + msg, true); });
            }
        });
    }

    private void showBuyerDialog() {
        if (buyers.isEmpty()) { toast("这个账号还没有添加观演人", true); return; }
        final String[] labels = new String[buyers.size()];
        final boolean[] checked = new boolean[buyers.size()];
        for (int i = 0; i < buyers.size(); i++) {
            JSONObject b = buyers.get(i);
            labels[i] = JsonExt.firstNonEmpty(JsonExt.str(b, "name"), "观演人") + "  " + maskId(JsonExt.str(b, "personal_id"));
            checked[i] = selectedBuyerIds.contains(JsonExt.str(b, "id"));
        }
        new AlertDialog.Builder(this)
                .setTitle("选择观演人（需要 " + config.count + " 位）")
                .setMultiChoiceItems(labels, checked, (d, which, isChecked) -> checked[which] = isChecked)
                .setPositiveButton("确定", (d, which) -> {
                    selectedBuyerIds.clear();
                    for (int i = 0; i < checked.length && i < buyers.size(); i++) if (checked[i]) selectedBuyerIds.add(JsonExt.str(buyers.get(i), "id"));
                    persistSelectedBuyers(true);
                    if (selectedBuyerIds.size() != config.count) toast("选了 " + selectedBuyerIds.size() + " 位，需要和购买数量一致", true);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void persistSelectedBuyers(boolean save) {
        JSONArray array = new JSONArray();
        List<String> names = new ArrayList<>();
        for (JSONObject b : buyers) {
            String id = JsonExt.str(b, "id");
            if (selectedBuyerIds.contains(id)) {
                array.put(b);
                names.add(JsonExt.firstNonEmpty(JsonExt.str(b, "name"), id));
            }
        }
        config.buyers = array.toString();
        config.buyerDisplay = joinNames(names);
        updateBuyerViews();
        if (save) { saveConfig(false); tvSaveStatus.setVisibility(View.GONE); } else updateSummary();
    }

    private String joinNames(List<String> names) {
        StringBuilder sb = new StringBuilder();
        for (String n : names) { if (sb.length() > 0) sb.append("、"); sb.append(n); }
        return sb.toString();
    }

    private void updateBuyerViews() {
        if (tvBuyers == null) return;
        if (selectedBuyerIds.isEmpty()) {
            if (buyers.isEmpty() && config.buyerDisplay != null && !config.buyerDisplay.isEmpty()) tvBuyers.setText(getString(R.string.selected, config.buyerDisplay));
            else tvBuyers.setText("还没选择观演人");
        } else {
            List<String> names = new ArrayList<>();
            for (JSONObject b : buyers) if (selectedBuyerIds.contains(JsonExt.str(b, "id"))) names.add(JsonExt.firstNonEmpty(JsonExt.str(b, "name"), "观演人"));
            if (!names.isEmpty()) tvBuyers.setText(getString(R.string.selected, joinNames(names)));
            else if (config.buyerDisplay != null && !config.buyerDisplay.isEmpty()) tvBuyers.setText(getString(R.string.selected, config.buyerDisplay));
            else tvBuyers.setText("还没选择观演人");
        }
        List<String> labels = new ArrayList<>();
        labels.add("不需要（电子票）");
        for (JSONObject a : addresses) {
            String name = JsonExt.firstNonEmpty(JsonExt.str(a, "name"), "收货人");
            String full = JsonExt.str(a, "prov") + JsonExt.str(a, "city") + JsonExt.str(a, "area") + JsonExt.str(a, "addr");
            labels.add(name + " · " + full);
        }
        long currentAddrId = JsonExt.num(JsonExt.parseObject(config.deliverInfo), "addr_id");
        int sel = 0;
        for (int i = 0; i < addresses.size(); i++) {
            if (JsonExt.num(addresses.get(i), "id", "addr_id") == currentAddrId && currentAddrId > 0) { sel = i + 1; break; }
        }
        if (sel == 0 && config.requiresDelivery && !addresses.isEmpty()) sel = 1;
        setSpinnerItems(spinnerAddress, addressAdapter, labels, sel);
        applyAddressSelection(sel, false);
    }

    private void applyAddressSelection(int position, boolean save) {
        if (position <= 0 || position > addresses.size()) {
            config.deliverInfo = "{}";
        } else {
            JSONObject a = addresses.get(position - 1);
            JSONObject d = new JSONObject();
            try {
                d.put("name", JsonExt.firstNonEmpty(JsonExt.str(a, "name"), config.contactName));
                d.put("tel", JsonExt.firstNonEmpty(JsonExt.str(a, "phone", "tel", "mobile"), config.contactPhone));
                d.put("addr_id", JsonExt.num(a, "id", "addr_id"));
                d.put("addr", JsonExt.str(a, "prov") + JsonExt.str(a, "city") + JsonExt.str(a, "area") + JsonExt.str(a, "addr"));
            } catch (Exception ignored) {}
            config.deliverInfo = d.toString();
        }
        if (save) { saveConfig(false); tvSaveStatus.setVisibility(View.GONE); }
    }

    // ------------------------------------------------------------------ 开始与停止

    private void startTaskFromUi() {
        TaskSnapshot current = TaskRepository.INSTANCE.current();
        if (current.active() || ConfigStore.active() != null) { toast("任务正在运行", true); showPage(0); return; }
        try { config = collectConfigFromUi(); } catch (Exception e) { toast(e.getMessage(), true); return; }
        String cred = etCredential.getText().toString().trim();
        if ("damai_app".equals(config.platform)) {
            if (!AppAutomationCoordinator.isAccessibilityEnabled(this)) {
                toast("请先到“工具”里开启无障碍服务", true);
                showPage(3);
                return;
            }
            if (!AppAutomationCoordinator.get().isServiceConnected()) {
                toast("已开启但尚未连接，请重新启用无障碍服务", true);
                showPage(3);
                return;
            }
            config.autoSubmit = switchAutoSubmit.isChecked();
        } else {
            String typedPid = CatalogService.parseProjectId(config.platform, etProject.getText().toString().trim());
            if (typedPid.isEmpty()) { toast("请填写有效的演出链接或编号", true); showPage(1); return; }
            if (!typedPid.equals(config.projectId) || config.screenId.isEmpty() || config.skuId.isEmpty()) {
                toast("请先点“查询场次和票档”，确认场次和票档", true);
                showPage(1);
                return;
            }
            if (config.needsCredential()) {
                try { CredentialVault.save(this, config.platform, cred); }
                catch (Exception e) { toast("凭证保存失败：" + message(e), true); return; }
            }
        }
        String err = TaskValidator.validate(config, config.needsCredential() ? cred : "");
        if (err != null) {
            toast(err, true);
            showPage(1);
            return;
        }
        if (config.isPurchase() && new SubmissionGuard(guardDir()).pending(config.platform) != null) {
            toast("还有一笔订单没有核对，请先到“工具”里处理", true);
            showPage(3);
            return;
        }
        if (!ConfigStore.save(this, config)) { toast("无法安全保存任务，请检查存储空间", true); return; }
        RunPlan plan = null;
        try {
            AlarmScheduler.cancel(this);
            plan = ConfigStore.arm(this, config, cred);
            if (plan.scheduled) {
                if (!AlarmScheduler.schedule(this, plan)) throw new IllegalStateException();
            } else {
                ContextCompat.startForegroundService(this, new Intent(this, TicketTaskService.class)
                        .setAction(TicketTaskService.ACTION_START).putExtra(RunPlan.EXTRA_ID, plan.id));
            }
            updateSummary();
        } catch (Exception e) {
            if (plan != null) ConfigStore.clear(this, plan.id);
            AlarmScheduler.cancel(this);
            TaskRepository.INSTANCE.resetIdle("未能启动，请检查闹钟权限、通知和系统存储后重试");
            toast("未启动任务，请检查权限和存储", true);
            showPage(3);
            return;
        }
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1001);
        }
        final RunPlan started = plan;
        if ("damai_app".equals(config.platform) && config.startAt <= 0) {
            if (DamaiAccessibilityService.isRecentlyActive(10 * 60_000L)) {
                toast("请手动切回大麦的演出详情页，工具会自动继续", true);
            } else {
                main.postDelayed(() -> {
                    if (ConfigStore.active() != null && started.id.equals(ConfigStore.active().id)
                            && !DamaiAccessibilityService.isRecentlyActive(10 * 60_000L)
                            && !AppAutomationCoordinator.launchDamai(this)) toast("没有安装大麦 App", true);
                }, 180);
            }
        }
        showPage(0);
    }

    private void stopTask() {
        TaskSnapshot current = TaskRepository.INSTANCE.current();
        RunPlan plan = ConfigStore.active();
        if (plan == null || !current.active()) { toast("当前没有正在运行的任务", false); return; }
        if (!plan.claimed) {
            AlarmScheduler.cancel(this);
            ConfigStore.clear(this, plan.id);
            current.status = Outcome.STOPPED;
            current.message = "已取消定时及启动请求";
            TaskRepository.INSTANCE.onSnapshot(current);
            updateSummary();
            return;
        }
        try {
            startService(new Intent(this, TicketTaskService.class).setAction(TicketTaskService.ACTION_STOP)
                    .putExtra(RunPlan.EXTRA_ID, plan.id));
        } catch (Exception e) {
            toast("停止失败，请在通知栏里停止任务", true);
        }
    }

    // ------------------------------------------------------------------ 任务状态与日志

    private void renderSnapshot(TaskSnapshot s) {
        tvHeroStatus.setText(s.statusLabel());
        tvHeroMessage.setText(s.message == null || s.message.isEmpty() ? s.title : s.message);
        boolean active = s.active();
        btnStop.setEnabled(active);
        btnStart.setEnabled(!active);
        btnStart.setText(active ? "正在运行" : "一键开始");
        FailureAdvisor.Advice advice = FailureAdvisor.analyze(s, TaskRepository.INSTANCE.logs());
        progressTask.setProgress(advice.progressPercent);
        tvProgressText.setText(advice.progressText);
        boolean idle = TaskSnapshot.IDLE.equals(s.status);
        cardDiagnosis.setVisibility(idle ? View.GONE : View.VISIBLE);
        if (!idle) {
            boolean inProgress = TaskSnapshot.WAITING.equals(s.status) || TaskSnapshot.RUNNING.equals(s.status);
            tvDiagnosisTitle.setText(inProgress ? "当前进度" : "结果与建议");
            tvDiagnosisHeadline.setText(advice.headline);
            tvDiagnosisDetail.setText(advice.detail);
            boolean hasIssue = advice.errors > 0 || advice.warnings > 0;
            tvLogAnalysis.setVisibility(hasIssue ? View.VISIBLE : View.GONE);
            if (hasIssue) {
                int total = advice.errors + advice.warnings;
                tvLogAnalysis.setText(getString(R.string.issue_count, total));
            }
            tvToolsLogAnalysis.setText(advice.logSummary);
        } else {
            tvToolsLogAnalysis.setText(advice.logSummary);
        }
        int color = getColor(R.color.brand_teal);
        if (Outcome.SUCCEEDED.equals(s.status) || Outcome.FOUND.equals(s.status)) color = getColor(R.color.success_green);
        else if (Outcome.ACTION_REQUIRED.equals(s.status) || Outcome.FAILED.equals(s.status)) color = getColor(R.color.brand_amber);
        progressTask.setProgressTintList(ColorStateList.valueOf(color));
        if (!active) { refreshGuardInfo(); updateSummary(); }
    }

    private void renderLogs() {
        if (tvHomeLogs == null) return;
        List<String> all = TaskRepository.INSTANCE.logs();
        if (all.isEmpty()) {
            tvHomeLogs.setText("还没有日志。");
            tvFullLogs.setText("还没有日志。");
        } else {
            StringBuilder home = new StringBuilder();
            int start = Math.max(0, all.size() - 8);
            for (int i = start; i < all.size(); i++) { if (home.length() > 0) home.append('\n'); home.append(all.get(i)); }
            tvHomeLogs.setText(home.toString());
            StringBuilder full = new StringBuilder();
            int fs = Math.max(0, all.size() - 220);
            for (int i = fs; i < all.size(); i++) { if (full.length() > 0) full.append('\n'); full.append(all.get(i)); }
            tvFullLogs.setText(full.toString());
        }
        renderSnapshot(TaskRepository.INSTANCE.current());
    }

    private void copyLogs() {
        String text = TaskRepository.INSTANCE.logsText();
        if (text.trim().isEmpty()) { toast("还没有日志", false); return; }
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("OneTicket 日志", text));
        toast("日志已复制", false);
    }

    private void runSelfTest() {
        String result = SelfTest.run();
        tvSelfTest.setText(result);
        tvSelfTest.setVisibility(View.VISIBLE);
        TaskRepository.INSTANCE.log("SYSTEM", result.split("\n")[0]);
        boolean ok = result.startsWith("本地自检：") && !result.contains("失败");
        toast(ok ? "自检通过" : "自检发现问题，请查看结果", !ok);
    }

    // ------------------------------------------------------------------ 工具

    private void refreshTools() {
        renderClockInfo();
        refreshCompatInfo();
        refreshGuardInfo();
        renderLogs();
    }

    private void renderClockInfo() {
        ClockSync.Sample s = ClockSync.lastSample();
        if (s == null) {
            tvClockInfo.setText(R.string.no_sample);
        } else {
            tvClockInfo.setText(getString(R.string.clock_status, s.source, s.offsetMs, s.rttMs,
                    s.uncertaintyMs, formatLocal(s.sampledAt)));
        }
    }

    private void syncClockNow() {
        if (ConfigStore.active() != null) { toast("任务已启动，不能手动修改本次校时", true); return; }
        btnSyncNow.setEnabled(false);
        btnSyncNow.setText("正在校准…");
        io.execute(() -> {
            try {
                ClockSync.sync();
                postUi(() -> { btnSyncNow.setEnabled(true); btnSyncNow.setText("重新校准"); renderClockInfo(); toast("校准完成", false); TaskRepository.INSTANCE.log("SYSTEM", "时间校准完成，偏差 " + ClockSync.offsetMs() + " 毫秒"); });
            } catch (Exception e) {
                final String msg = message(e);
                postUi(() -> { btnSyncNow.setEnabled(true); btnSyncNow.setText("重新校准"); toast("校准失败：" + msg, true); });
            }
        });
    }

    private void refreshCompatInfo() {
        if (tvCompatInfo == null) return;
        boolean notif = NotificationManagerCompat.from(this).areNotificationsEnabled();
        boolean access = AppAutomationCoordinator.isAccessibilityEnabled(this);
        boolean battery;
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            battery = pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
        } catch (Exception e) { battery = false; }
        boolean damai = getPackageManager().getLaunchIntentForPackage("cn.damai") != null;
        boolean exact = AlarmScheduler.canScheduleExact(this);
        String exactText = Build.VERSION.SDK_INT < 31 ? "不需要设置" : (exact ? "已允许" : "未允许");
        String service = access ? (AppAutomationCoordinator.get().isServiceConnected() ? "已连接" : "已开启但未连接") : "未开启";
        tvCompatInfo.setText(getString(R.string.environment_status, Build.VERSION.RELEASE, Build.VERSION.SDK_INT,
                notif ? "已开启" : "未开启", service, damai ? "已安装" : "未安装", exactText, battery ? "已忽略" : "未忽略"));
    }

    private SubmissionGuard.Pending firstPending() {
        SubmissionGuard guard = new SubmissionGuard(guardDir());
        SubmissionGuard.Pending dm = guard.pending("damai_app");
        SubmissionGuard.Pending bili = guard.pending("bilibili");
        return dm == null || ("bilibili".equals(currentPlatform) && bili != null) ? bili : dm;
    }

    private void refreshGuardInfo() {
        if (tvGuardInfo == null) return;
        SubmissionGuard.Pending p = firstPending();
        if (p == null) {
            cardPending.setVisibility(View.GONE);
            btnAckPending.setEnabled(false);
        } else {
            cardPending.setVisibility(View.VISIBLE);
            tvGuardInfo.setText(getString(R.string.guard_status, TaskConfig.platformName(p.platform), formatLocal(p.createdAt)));
            btnAckPending.setEnabled(!TaskRepository.INSTANCE.current().active());
        }
    }

    private void acknowledgePendingOrder() {
        SubmissionGuard sg = new SubmissionGuard(guardDir());
        SubmissionGuard.Pending p = firstPending();
        if (p == null) { refreshGuardInfo(); return; }
        new AlertDialog.Builder(this)
                .setTitle("已经核对过官方订单了吗？")
                .setMessage("确认之前，请先到" + TaskConfig.platformName(p.platform) + "的订单页查看订单和待支付状态。清除标记后才能再次提交订单。")
                .setPositiveButton("已核对，清除标记", (d, w) -> {
                    boolean ok = !TaskRepository.INSTANCE.current().active() && sg.acknowledge(p.platform, p.id);
                    toast(ok ? "标记已清除" : "清除失败，请刷新后重试", !ok);
                    if (ok) TaskRepository.INSTANCE.log("SYSTEM", "已核对订单，清除待核对标记");
                    refreshGuardInfo();
                })
                .setNegativeButton("取消", null).show();
    }

    private void openUrl(String url) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (i.resolveActivity(getPackageManager()) == null) { toast("没有可以打开链接的浏览器", true); return; }
            startActivity(i);
        } catch (Exception e) { toast("无法打开链接", true); }
    }

    private void openSettings(Intent intent, String errorText) {
        try { intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); startActivity(intent); }
        catch (Exception e) { toast(errorText, true); }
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
        } catch (Exception e) { openSettings(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())), "无法打开通知设置"); }
    }

    private void openExactAlarmSettings() {
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                startActivity(new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + getPackageName())));
            } catch (Exception e) {
                openSettings(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())), "无法打开闹钟权限设置");
            }
        } else {
            toast("这个系统版本不需要设置闹钟权限", false);
        }
    }

    private void openBatterySettings() {
        openSettings(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS), "无法打开电池优化设置");
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        refreshTools();
    }

    // ------------------------------------------------------------------ 工具方法

    private void setLoadingState(boolean loading, String message) {
        btnLoadProject.setEnabled(!loading);
        btnLoadBuyers.setEnabled(!loading);
        spinnerScreen.setEnabled(!loading);
        spinnerTicket.setEnabled(!loading);
        tvLoadStatus.setVisibility(View.VISIBLE);
        tvLoadStatus.setText(message == null ? "" : message);
    }

    private void pickDateTime(final EditText target) {
        TimeZone tz = TimeZone.getTimeZone(TZ);
        Calendar cal = Calendar.getInstance(tz);
        String existing = target.getText().toString().trim();
        if (!existing.isEmpty()) {
            try { cal.setTimeInMillis(parseBeijing(existing)); } catch (Exception ignored) { cal.setTimeInMillis(System.currentTimeMillis() + 5 * 60_000L); }
        } else {
            cal.setTimeInMillis(System.currentTimeMillis() + 5 * 60_000L);
        }
        final int year = cal.get(Calendar.YEAR), month = cal.get(Calendar.MONTH), day = cal.get(Calendar.DAY_OF_MONTH);
        new DatePickerDialog(this, (view, y, m, d) -> new TimePickerDialog(this, (tv, hour, minute) -> {
            Calendar chosen = Calendar.getInstance(tz);
            chosen.set(y, m, d, hour, minute, 0);
            chosen.set(Calendar.MILLISECOND, 0);
            target.setText(formatBeijing(chosen.getTimeInMillis()));
            updateSummaryFromUiQuietly();
        }, cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE), true).show(), year, month, day).show();
    }

    private long parseBeijingOrThrow(String raw, String label) {
        String text = raw == null ? "" : raw.trim();
        if (text.isEmpty()) throw new IllegalArgumentException("请填写" + label);
        try { return parseBeijing(text); }
        catch (Exception e) { throw new IllegalArgumentException(label + "格式不对，请按“年-月-日 时:分:秒”填写"); }
    }

    private static long parseBeijing(String raw) throws Exception {
        String text = raw.trim().replace('T', ' ');
        if (text.matches("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}")) text += ":00";
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA);
        f.setLenient(false);
        f.setTimeZone(TimeZone.getTimeZone(TZ));
        Date d = f.parse(text);
        if (d == null || !text.equals(f.format(d))) throw new IllegalArgumentException("日期格式不对");
        return d.getTime();
    }

    private static String formatBeijing(long epochMs) {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA);
        f.setTimeZone(TimeZone.getTimeZone(TZ));
        return f.format(new Date(epochMs));
    }

    private static String shortDateTime(long epochMs) {
        SimpleDateFormat f = new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA);
        f.setTimeZone(TimeZone.getTimeZone(TZ));
        return f.format(new Date(epochMs));
    }

    private static String formatLocal(long epochMs) {
        return new SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA).format(new Date(epochMs));
    }

    private static int parseInt(String raw, int fallback) {
        try { return Integer.parseInt(raw.trim()); } catch (Exception e) { return fallback; }
    }

    private static long parseLong(String raw, long fallback) {
        try { return Long.parseLong(raw.trim()); } catch (Exception e) { return fallback; }
    }

    private static List<JSONObject> toObjectList(JSONArray array) {
        List<JSONObject> out = new ArrayList<>();
        if (array == null) return out;
        for (int i = 0; i < array.length(); i++) {
            JSONObject o = array.optJSONObject(i);
            if (o != null) out.add(o);
        }
        return out;
    }

    private static String maskId(String id) {
        if (id == null) return "";
        if (id.length() <= 7) return id;
        return id.substring(0, 3) + "********" + id.substring(id.length() - 4);
    }

    private static String message(Throwable e) {
        if (e == null) return "未知错误";
        String m = e.getMessage();
        return m == null || m.trim().isEmpty() ? e.getClass().getSimpleName() : m;
    }

    private void toast(String msg, boolean longDuration) {
        Toast.makeText(this, msg == null ? "" : msg, longDuration ? Toast.LENGTH_LONG : Toast.LENGTH_SHORT).show();
    }

    private void postUi(Runnable r) {
        main.post(() -> { if (!isActivityGone()) r.run(); });
    }
}
