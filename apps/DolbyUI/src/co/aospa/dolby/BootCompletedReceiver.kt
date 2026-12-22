/*
 * Copyright (C) 2023-24 Paranoid Android
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package co.aospa.dolby

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

private const val TAG = "DolbyAtmos-Boot"

class BootCompletedReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        Log.d(TAG, "Received intent: ${intent.action}")
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) {
            return
        }

        Log.i(TAG, "Boot completed, starting dolby with resilient retry")
        Thread {
            var retries = 10
            while (retries > 0) {
                try {
                    DolbyController.getInstance(context).onBootCompleted()
                    Log.i(TAG, "Dolby initialized successfully on boot")
                    break
                } catch (e: Exception) {
                    retries--
                    Log.w(TAG, "audioserver not ready yet for Dolby, retrying in 2s... ($retries left)", e)
                    try {
                        Thread.sleep(2000)
                    } catch (_: InterruptedException) {
                    }
                }
            }
        }.start()
    }
}
