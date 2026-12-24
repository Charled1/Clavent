package dev.clavent.engine;

import android.os.Bundle;

/** The :engine process (EngineService). Only the app's own UI process binds it: the service is not exported. */
interface IEngineService {
    /** Node already ran in this process (it starts once per process). */
    boolean isRunning();

    /** Pid of the :engine process, to kill a stale or stuck engine. */
    int pid();

    /**
     * Starts Node; returns the app ends of the SDK pipes: "sdk_in" (write) and "sdk_out" (read), as ParcelFileDescriptor.
     * [launchValues] carries the JSON EngineLaunchValues ("launch_values") the main process built for this start,
     * so the :engine process never reads SharedPreferences itself (P0-5).
     */
    Bundle start(in Bundle launchValues);
}
