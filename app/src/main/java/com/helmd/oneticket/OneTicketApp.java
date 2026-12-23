package com.helmd.oneticket;

import android.app.Application;
import android.util.DisplayMetrics;

import com.helmd.oneticket.core.BiliSignals;
import com.helmd.oneticket.core.TaskRepository;
import com.helmd.oneticket.automation.InputBridgeServer;
import com.helmd.oneticket.automation.ShizukuBridge;
import com.helmd.oneticket.util.Notifications;

public class OneTicketApp extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        try {
            DisplayMetrics dm = getResources().getDisplayMetrics();
            BiliSignals.init(dm.widthPixels, dm.heightPixels, dm.densityDpi, dm.heightPixels);
        } catch (Exception ignored) {}
        Notifications.ensureChannels(this);
        InputBridgeServer.get().start(this);
        ShizukuBridge.init(this);
        TaskRepository.INSTANCE.log("SYSTEM", "OneTicket 已启动（Android " + android.os.Build.VERSION.RELEASE + " / API " + android.os.Build.VERSION.SDK_INT + "）");
    }
}
