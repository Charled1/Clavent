// Source: DSH-Android app/src/main/java/io/github/jackwener/dsh/engine/NodeRuntime.kt
// DSH_REF: 283a6eafeba171f744951c0d4f3182e47f8f197f
// Licensed under the Apache License, Version 2.0 (see NOTICE).
package io.github.jackwener.dsh.engine

// Package must match the JNI symbol exported by libdshengine.so (Java_io_github_jackwener_dsh_engine_NodeRuntime_nativeStart).

/** JNI entry into libdshengine.so, which calls node::Start on the given fds. `args` excludes argv[0]. */
object NodeRuntime {
    init {
        System.loadLibrary("c++_shared")
        System.loadLibrary("node")
        System.loadLibrary("dshengine")
    }

    @JvmStatic
    external fun nativeStart(
        args: Array<String>,
        stdinFd: Int,
        stdoutFd: Int,
        stderrFd: Int,
    ): Int
}
