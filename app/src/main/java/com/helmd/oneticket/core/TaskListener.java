package com.helmd.oneticket.core;

public interface TaskListener {
    void onSnapshot(TaskSnapshot snapshot);
    void onLog(String level, String message);
}
