package com.downloadmaster.core.engine

import java.io.File
import kotlinx.coroutines.runBlocking

/** Child process for the kill test: starts a download and waits to be killed. */
object CrashMain {
    @JvmStatic
    fun main(args: Array<String>) {
        runBlocking {
            val root = File(args[1])
            val harness = Harness(root, InMemoryStore(File(root, "store.bin")))
            harness.add(args[0], "crash.bin")
            Thread.sleep(60_000)
        }
    }
}
