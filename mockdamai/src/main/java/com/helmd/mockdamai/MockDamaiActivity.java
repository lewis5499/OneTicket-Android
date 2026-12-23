package com.helmd.mockdamai;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * TEST FIXTURE ONLY. A tiny fake "cn.damai" app that reproduces the relevant view-id and
 * text structure so OneTicket's real AccessibilityService can be exercised end to end on an
 * emulator without touching the real ticketing app or any account.
 */
public class MockDamaiActivity extends Activity {
    private static final String TAG = "MockDamai";
    private int ticketCount = 1;
    private boolean secondPriceSelected = false;
    private final List<View> viewerRows = new ArrayList<>();
    private final List<Boolean> viewerSelected = new ArrayList<>();
    private Button submitButton;

    private int dp(int v) { return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()); }

    private TextView text(String s, float sp) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(Color.rgb(20, 30, 28));
        t.setPadding(dp(8), dp(8), dp(8), dp(8));
        return t;
    }

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Log.i(TAG, "SCREEN=DETAIL");
        showDetail();
    }

    private void showDetail() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(24), dp(40), dp(24), dp(24));
        root.setBackgroundColor(Color.WHITE);
        root.addView(text("MockDamai 测试专用假应用（非真实大麦）", 14));
        root.addView(text("测试演出 · 详情页", 26));
        TextView desc = text("此应用仅用于 OneTicket 的自动化端到端测试，不代表任何真实票务平台。\n点击下方“立即购买”进入票档页。", 15);
        root.addView(desc);
        View spacer = new View(this);
        root.addView(spacer, new LinearLayout.LayoutParams(1, 0, 1f));

        FrameLayout bar = new FrameLayout(this);
        bar.setId(R.id.trade_project_detail_purchase_status_bar_container_fl);
        bar.setClickable(true);
        bar.setBackgroundColor(Color.rgb(15, 118, 110));
        TextView buy = text("立即购买", 20);
        buy.setId(R.id.tv_left_main_text);
        buy.setTextColor(Color.WHITE);
        buy.setGravity(Gravity.CENTER);
        bar.addView(buy, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(64)));
        bar.setOnClickListener(v -> { Log.i(TAG, "CLICK=entry"); showSku(); });
        root.addView(bar, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(72)));
        setContentView(root);
    }

    private void showSku() {
        Log.i(TAG, "SCREEN=SKU");
        secondPriceSelected = false;
        ticketCount = 1;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(36), dp(20), dp(20));
        root.setBackgroundColor(Color.WHITE);
        root.addView(text("MockDamai 测试专用 · 票档页", 14));
        root.addView(text("选择票档（序号 0 / 1）", 22));
        root.addView(text("序号 1 为可用测试票档（模拟 680 元）；序号 0 点击不生效。", 13));

        LinearLayout priceBox = new LinearLayout(this);
        priceBox.setId(R.id.project_detail_perform_price_flowlayout);
        priceBox.setOrientation(LinearLayout.HORIZONTAL);
        priceBox.setPadding(0, dp(20), 0, dp(20));
        for (int i = 0; i < 2; i++) {
            final int idx = i;
            FrameLayout option = new FrameLayout(this);
            option.setClickable(true);
            option.setBackgroundColor(i == 0 ? Color.rgb(226, 232, 240) : Color.rgb(204, 251, 241));
            TextView label = text(i == 0 ? "序号0 / ¥480（点击不生效）" : "序号1 / ¥680", 14);
            label.setGravity(Gravity.CENTER);
            option.addView(label, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            option.setOnClickListener(v -> {
                if (idx == 1) {
                    secondPriceSelected = true;
                    option.setSelected(true);
                    Log.i(TAG, "CLICK=price1");
                    showSkuState();
                } else {
                    Log.i(TAG, "CLICK=price0_ignored");
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(92), 1f);
            lp.setMargins(dp(4), 0, dp(4), 0);
            priceBox.addView(option, lp);
        }
        root.addView(priceBox);

        root.addView(text("购买数量", 18));
        LinearLayout numRow = new LinearLayout(this);
        numRow.setId(R.id.layout_num);
        numRow.setOrientation(LinearLayout.HORIZONTAL);
        numRow.setGravity(Gravity.CENTER_VERTICAL);
        Button minus = new Button(this);
        minus.setId(R.id.img_jian);
        minus.setText("−");
        minus.setClickable(true);
        minus.setOnClickListener(v -> { ticketCount = Math.max(1, ticketCount - 1); showSkuState(); });
        TextView countView = text(String.valueOf(ticketCount), 22);
        countView.setGravity(Gravity.CENTER);
        countView.setPadding(dp(24), dp(8), dp(24), dp(8));
        Button plus = new Button(this);
        plus.setId(R.id.img_jia);
        plus.setText("+");
        plus.setClickable(true);
        plus.setOnClickListener(v -> { ticketCount = Math.min(2, ticketCount + 1); Log.i(TAG, "CLICK=plus count=" + ticketCount); showSkuState(); });
        numRow.addView(minus); numRow.addView(countView); numRow.addView(plus);
        root.addView(numRow);

        View spacer = new View(this);
        root.addView(spacer, new LinearLayout.LayoutParams(1, 0, 1f));
        Button confirm = new Button(this);
        confirm.setId(R.id.btn_buy_view);
        confirm.setText("确定");
        confirm.setEnabled(false);
        confirm.setOnClickListener(v -> { Log.i(TAG, "CLICK=confirm"); showBuyer(); });
        root.addView(confirm, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(60)));
        setContentView(root);
        updateSkuState(root);
    }

    private void showSkuState() {
        View root = getWindow().getDecorView().getRootView();
        updateSkuState(root);
        // Update the numeric count TextView (the only direct TextView with digits inside layout_num).
        LinearLayout numRow = findViewById(R.id.layout_num);
        if (numRow != null) {
            for (int i = 0; i < numRow.getChildCount(); i++) {
                View c = numRow.getChildAt(i);
                if (c instanceof TextView && c.getId() != R.id.img_jian && c.getId() != R.id.img_jia) {
                    ((TextView) c).setText(String.valueOf(ticketCount));
                }
            }
        }
    }

    private void updateSkuState(View root) {
        Button confirm = root.findViewById(R.id.btn_buy_view);
        if (confirm != null) confirm.setEnabled(secondPriceSelected && ticketCount == 2);
    }

    private void showBuyer() {
        Log.i(TAG, "SCREEN=BUYER");
        viewerRows.clear(); viewerSelected.clear();
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(24), dp(40), dp(24), dp(24));
        root.setBackgroundColor(Color.WHITE);
        root.addView(text("MockDamai 测试专用 · 选择观演人", 14));
        root.addView(text("请选择 2 位观演人：Alice、Bob", 22));
        LinearLayout list = new LinearLayout(this);
        list.setId(R.id.recycler_main);
        list.setOrientation(LinearLayout.VERTICAL);
        for (String name : new String[]{"Alice", "Bob"}) {
            final int index = viewerRows.size();
            TextView row = text(name + "  ·  身份证 3301********000" + (index + 1), 18);
            row.setClickable(true);
            row.setPadding(dp(16), dp(22), dp(16), dp(22));
            row.setBackgroundColor(Color.rgb(241, 245, 249));
            viewerSelected.add(false);
            row.setOnClickListener(v -> {
                boolean next = !viewerSelected.get(index);
                viewerSelected.set(index, next);
                row.setSelected(next);
                row.setBackgroundColor(next ? Color.rgb(153, 246, 228) : Color.rgb(241, 245, 249));
                Log.i(TAG, "CLICK=viewer_" + name + "_selected=" + next);
                updateSubmit();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, dp(6), 0, dp(6));
            list.addView(row, lp);
            viewerRows.add(row);
        }
        root.addView(list);
        View spacer = new View(this);
        root.addView(spacer, new LinearLayout.LayoutParams(1, 0, 1f));
        submitButton = new Button(this);
        submitButton.setText("提交订单");
        submitButton.setEnabled(false);
        submitButton.setOnClickListener(v -> { Log.i(TAG, "CLICK=submit"); showSuccess(); });
        root.addView(submitButton, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(64)));
        setContentView(root);
        updateSubmit();
    }

    private void updateSubmit() {
        if (submitButton == null) return;
        int selected = 0;
        for (Boolean b : viewerSelected) if (b) selected++;
        submitButton.setEnabled(selected == 2);
        Log.i(TAG, "SUBMIT_ENABLED=" + (selected == 2) + " selected=" + selected);
    }

    private void showSuccess() {
        Log.i(TAG, "SCREEN=SUCCESS_CLICKED");
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(24), dp(40), dp(24), dp(24));
        root.setBackgroundColor(Color.WHITE);
        root.addView(text("MockDamai 测试专用", 14));
        root.addView(text("提交成功（仅测试夹具，不是真实订单）", 24));
        TextView paid = text("测试夹具不会发起任何真实支付。", 16);
        root.addView(paid);
        setContentView(root);
    }
}
