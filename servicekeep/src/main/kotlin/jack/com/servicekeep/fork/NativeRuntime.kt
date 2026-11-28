/*
 * Copyright 2017-2026 Jack Xu (xuningjack)
 * Licensed under the Apache License, Version 2.0.
 */
package jack.com.servicekeep.fork

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File

/**
 * Legacy C-layer fork helper (retained for historical reference only; not packaged in v2.0+).
 */
@Deprecated("Replaced by KeepAliveManager (JobScheduler + foreground service) on Android 5.0+")
object NativeRuntime {

    private var libraryLoaded = false

    @Synchronized
    fun ensureLibraryLoaded(): Boolean {
        if (!libraryLoaded) {
            try {
                System.loadLibrary("helper")
                libraryLoaded = true
            } catch (e: UnsatisfiedLinkError) {
                e.printStackTrace()
            }
        }
        return libraryLoaded
    }

    fun runLocalUserCommand(
        packageName: String,
        command: String,
        stringBuilder: StringBuilder?
    ): Boolean {
        return try {
            val process = Runtime.getRuntime().exec("sh")
            DataOutputStream(process.outputStream).use { output ->
                output.writeBytes("cd /data/data/$packageName\n")
                output.writeBytes("$command &\n")
                output.writeBytes("exit\n")
                output.flush()
            }
            process.waitFor()
            val result = DataInputStream(process.inputStream).use { input ->
                val buffer = ByteArray(input.available())
                input.read(buffer)
                String(buffer)
            }
            stringBuilder?.append("CMD Result:\n")?.append(result)
            true
        } catch (e: Exception) {
            stringBuilder?.append("Exception")?.append(e.message)
            false
        }
    }

    fun runExecutable(
        packageName: String,
        soFileName: String,
        soFile: String,
        serviceName: String
    ): String {
        val path = "/data/data/$packageName"
        val cmd1 = "$path/lib/$soFileName"
        val cmd2 = "$path/$soFile"
        val cmd2A1 = "$path/$soFile $serviceName"
        val cmd3 = "chmod 777 $cmd2"
        val cmd4 = "dd if=$cmd1 of=$cmd2"
        val sb = StringBuilder()
        if (!File("/data/data/$soFile").exists()) {
            runLocalUserCommand(packageName, cmd4, sb)
            sb.append(';')
        }
        runLocalUserCommand(packageName, cmd3, sb)
        sb.append(';')
        runLocalUserCommand(packageName, cmd2A1, sb)
        sb.append(';')
        return sb.toString()
    }

    external fun startService(srvname: String, sdpath: String)
}
