/*
 * Copyright 2017-2026 Jack Xu (xuningjack)
 * Licensed under the Apache License, Version 2.0.
 */
package jack.com.servicekeep.utils

import android.content.Context
import android.os.Environment
import java.io.File
import java.io.FileOutputStream

/**
 * File helper utilities.
 */
object FileUtils {

    private var cacheRootPath: String = ""

    @JvmStatic
    fun isSdCardAvailable(): Boolean =
        Environment.getExternalStorageState() == Environment.MEDIA_MOUNTED

    @JvmStatic
    fun createRootPath(context: Context): String {
        val externalCache = if (isSdCardAvailable()) context.externalCacheDir else null
        cacheRootPath = (externalCache ?: context.cacheDir).path
        return cacheRootPath
    }

    private fun createDir(dirPath: String): String {
        return try {
            val dir = File(dirPath)
            if (!dir.exists()) {
                dir.mkdirs()
            }
            dir.absolutePath
        } catch (e: Exception) {
            e.printStackTrace()
            dirPath
        }
    }

    @JvmStatic
    fun getImageCachePath(context: Context): String =
        createDir("${createRootPath(context)}${File.separator}img${File.separator}")

    @JvmStatic
    fun getImageCropCachePath(context: Context): String =
        createDir("${createRootPath(context)}${File.separator}imgCrop${File.separator}")

    @JvmStatic
    fun deleteFileOrDirectory(file: File) {
        try {
            if (file.isFile) {
                file.delete()
                return
            }
            if (file.isDirectory) {
                val childFiles = file.listFiles()
                if (childFiles.isNullOrEmpty()) {
                    file.delete()
                    return
                }
                for (child in childFiles) {
                    deleteFileOrDirectory(child)
                }
                file.delete()
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    @JvmStatic
    fun writeFileSdcard(filePath: String, content: String, isAppend: Boolean) {
        try {
            FileOutputStream(filePath, isAppend).use { fout ->
                fout.write(content.toByteArray())
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
}
