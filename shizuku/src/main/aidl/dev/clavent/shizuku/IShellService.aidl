package dev.clavent.shizuku;

/** Runs inside Shizuku's shell-uid (2000) user service process. */
interface IShellService {
    void destroy() = 16777114;
    /** Runs `sh -c cmd`; returns "<exitCode>\n<combined output>". */
    String exec(String cmd, long timeoutMs) = 1;
    /** Creates the background (agent) virtual display; returns its displayId or -1 (see lastDisplayError). */
    int createDisplay(int width, int height, int dpi) = 2;
    void releaseDisplay(int displayId) = 3;
    /** Latest frame of the display as JPEG, scaled to at most maxWidth px wide (0 = full size); null if none yet. */
    byte[] captureDisplay(int displayId, int maxWidth) = 4;
    /** "taskId\tdisplayId\tpackage\tvisible" per line, most recent first; null when unavailable. */
    String tasks() = 5;
    /** Moves a task (and its activities) to another display. */
    boolean moveTask(int taskId, int displayId) = 6;
    String lastDisplayError() = 7;
}
