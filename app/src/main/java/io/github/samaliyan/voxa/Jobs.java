package io.github.samaliyan.voxa;

import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** The queue of recordings to transcribe, and change notifications for the screens. */
final class Jobs {
    private Jobs() {}

    private static final List<Job> queue = new ArrayList<>();
    private static Job current;
    private static final List<Runnable> listeners = new ArrayList<>();
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static volatile boolean posted;
    private static long lastPost;

    static synchronized void add(Job j) {
        for (Job q : queue) if (q.id == j.id) return;
        if (current != null && current.id == j.id) return;
        queue.add(j);
        notifyChanged();
    }

    /** Next job to run, or null when the queue is empty. Called by the worker thread. */
    static synchronized Job next() {
        current = queue.isEmpty() ? null : queue.remove(0);
        notifyChanged();
        return current;
    }

    static synchronized void finished(Job j) {
        if (current == j) current = null;
        notifyChanged();
    }

    static synchronized Job current() {
        return current;
    }

    static synchronized boolean hasWork() {
        return current != null || !queue.isEmpty();
    }

    /** Running job first, then the queue. */
    static synchronized List<Job> all() {
        List<Job> l = new ArrayList<>();
        if (current != null) l.add(current);
        l.addAll(queue);
        return l;
    }

    static synchronized Job find(long id) {
        if (current != null && current.id == id) return current;
        for (Job j : queue) if (j.id == id) return j;
        return null;
    }

    static synchronized Set<Long> ids() {
        Set<Long> s = new HashSet<>();
        for (Job j : all()) s.add(j.id);
        return s;
    }

    /** Stops the running job or takes a waiting one out of the queue. */
    static synchronized void cancel(long id) {
        if (current != null && current.id == id) {
            current.cancel = true;
            Pipeline.abortRunning();
        }
        for (int i = queue.size() - 1; i >= 0; i--) {
            if (queue.get(i).id == id) {
                Job j = queue.remove(i);
                j.cancel = true;
                Pipeline.markCancelledInQueue(j);
            }
        }
        notifyChanged();
    }

    static void addListener(Runnable r) {
        synchronized (listeners) { listeners.add(r); }
    }

    static void removeListener(Runnable r) {
        synchronized (listeners) { listeners.remove(r); }
    }

    /** Tells the screens that something changed; at most about four times a second. */
    static void notifyChanged() {
        if (posted) return;
        posted = true;
        long delay = Math.max(0, 250 - (System.currentTimeMillis() - lastPost));
        main.postDelayed(() -> {
            posted = false;
            lastPost = System.currentTimeMillis();
            List<Runnable> copy;
            synchronized (listeners) { copy = new ArrayList<>(listeners); }
            for (Runnable r : copy) r.run();
        }, delay);
    }
}
