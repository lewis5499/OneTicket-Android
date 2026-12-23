package com.helmd.oneticket.core;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;

/** In-process single source of truth for UI and foreground service. */
public final class TaskRepository implements TaskListener {
    public static final TaskRepository INSTANCE = new TaskRepository();
    private static final int MAX_LOGS = 500;

    private volatile TaskSnapshot current = new TaskSnapshot();
    private final ArrayDeque<String> logs = new ArrayDeque<>();
    private final CopyOnWriteArrayList<TaskListener> listeners = new CopyOnWriteArrayList<>();
    private final SimpleDateFormat fmt = new SimpleDateFormat("HH:mm:ss.SSS", Locale.CHINA);

    private TaskRepository() {}

    public void addListener(TaskListener l) {
        if (l != null && !listeners.contains(l)) listeners.add(l);
    }

    public void removeListener(TaskListener l) { listeners.remove(l); }

    public TaskSnapshot current() { return current.copy(); }

    public synchronized List<String> logs() { return new ArrayList<>(logs); }

    public synchronized String logsText() {
        StringBuilder sb = new StringBuilder();
        for (String line : logs) sb.append(line).append('\n');
        return sb.toString();
    }

    @Override public void onSnapshot(TaskSnapshot snapshot) {
        current = snapshot.copy();
        for (TaskListener l : listeners) l.onSnapshot(current.copy());
    }

    @Override public void onLog(String level, String message) {
        String line;
        synchronized (this) {
            line = fmt.format(new Date()) + " [" + level + "] " + message;
            logs.addLast(line);
            while (logs.size() > MAX_LOGS) logs.removeFirst();
        }
        for (TaskListener l : listeners) l.onLog(level, message);
    }

    public void log(String level, String message) { onLog(level, message); }

    public synchronized void clearLogs() { logs.clear(); }

    public void resetIdle(String message) {
        TaskSnapshot s = new TaskSnapshot();
        s.message = message;
        onSnapshot(s);
    }
}
