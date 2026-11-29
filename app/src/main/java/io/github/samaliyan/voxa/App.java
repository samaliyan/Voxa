package io.github.samaliyan.voxa;

import android.app.Application;
import android.content.Context;

public final class App extends Application {
    private static App instance;

    static Context get() {
        return instance;
    }

    @Override public void onCreate() {
        super.onCreate();
        instance = this;
        WorkService.channels(this);
        // transcripts left "running" by a closed app can be continued
        new Thread(() -> Store.markInterrupted(this), "startup").start();
    }
}
