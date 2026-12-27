package com.castla.mirror.prex

import android.content.Context
import android.hardware.camera2.CameraManager
import android.os.Handler
import android.os.Looper
import android.webkit.WebView

/**
 * While any app has a camera open, the voicebox lets go of the microphone: the voicebox
 * listens all the time and, on EMUI, the camera then cannot record video or moving
 * pictures. It takes the microphone back once every camera is closed again.
 */
class CameraYield(context: Context, private val webView: WebView) {
    private val cameras = context.getSystemService(CameraManager::class.java)
    private val inUse = mutableSetOf<String>()

    private val callback = object : CameraManager.AvailabilityCallback() {
        override fun onCameraUnavailable(cameraId: String) {
            if (inUse.add(cameraId) && inUse.size == 1) tell(true)
        }

        override fun onCameraAvailable(cameraId: String) {
            if (inUse.remove(cameraId) && inUse.isEmpty()) tell(false)
        }
    }

    fun start() = cameras.registerAvailabilityCallback(callback, Handler(Looper.getMainLooper()))

    fun stop() = cameras.unregisterAvailabilityCallback(callback)

    private fun tell(yielded: Boolean) =
        webView.evaluateJavascript("window.PrexMic && window.PrexMic.yieldTo($yielded);", null)
}
