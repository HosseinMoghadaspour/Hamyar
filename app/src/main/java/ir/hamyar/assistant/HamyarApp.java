package ir.hamyar.assistant;

import android.app.Application;

/** Application entry point: installs the crash logger before any activity starts. */
public class HamyarApp extends Application {

    @Override
    public void onCreate() {
        super.onCreate();
        CrashReport.install(this);
    }
}
