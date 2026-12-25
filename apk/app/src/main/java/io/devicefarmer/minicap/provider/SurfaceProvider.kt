/*
 * Copyright (C) 2020 Orange
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *        http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package io.devicefarmer.minicap.provider

import android.graphics.Rect
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.net.LocalSocket
import android.os.Build
import android.os.IBinder
import android.util.Size
import io.devicefarmer.minicap.output.ScreenshotOutput
import io.devicefarmer.minicap.utils.DisplayInfo
import io.devicefarmer.minicap.utils.DisplayManager
import io.devicefarmer.minicap.utils.DisplayManagerGlobal
import io.devicefarmer.minicap.utils.SurfaceControl
import io.devicefarmer.minicap.utils.Logger
import java.io.PrintStream
import kotlin.system.exitProcess

/**
 * Provides screen images by mirroring the display into an [ImageReader]. This is pretty similar
 * to the native version of minicap but here it is done at a higher level making things a bit
 * easier.
 */
class SurfaceProvider(displayId: Int, targetSize: Size, orientation: Int) : BaseProvider(displayId, targetSize, orientation) {
    constructor(display: Int) : this(display, currentScreenSize(display), currentRotation(display))

    companion object {
        private val log: Logger = Logger(SurfaceProvider::class.java.simpleName)

        private fun currentScreenSize(displayId: Int): Size {
            return currentDisplayInfo(displayId).run {
                Size(this.size.width, this.size.height)
            }
        }

        private fun currentRotation(displayId: Int): Int = currentDisplayInfo(displayId).rotation

        private fun currentDisplayInfo(displayId: Int): DisplayInfo {
            return DisplayManagerGlobal.getDisplayInfo(displayId)
        }
    }

    private var display: IBinder? = null
    private var virtualDisplay: VirtualDisplay? = null

    val displayInfo: DisplayInfo = DisplayManagerGlobal.getDisplayInfo(displayId)

    override fun getScreenSize(): Size = displayInfo.size


    override fun screenshot(printer: PrintStream) {
        init(ScreenshotOutput(printer))
        initSurface {
            super.onImageAvailable(it)
            exitProcess(0)
        }
    }

    /**
     *
     */
    override fun onConnection(socket: LocalSocket) {
        super.onConnection(socket)
        initSurface()
    }

    /**
     * Setup the Surface between the display and an ImageReader so that we can grab the
     * screen. The API is chosen by SDK level: Android 14 and later mirror through a virtual
     * display. Android 15 has no `SurfaceControl.createDisplay` anymore, and on Android 14 it
     * only creates a virtual display of 1x1 pixels that is resized later, so the first frame can
     * be a single pixel of the screen or black. Without a working display, minicap exits instead
     * of streaming no frames.
     */
    private fun initSurface(l: ImageReader.OnImageAvailableListener) {
        // Before the display starts: the reader doesn't report images that came before it had a
        // listener, and a static screen may never send another one. The listener runs on the main
        // looper, so not before this method returns.
        getImageReader().setOnImageAvailableListener(l, handler)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                initVirtualDisplay()
            } else {
                initSurfaceControlDisplay()
            }
        } catch (e: Exception) {
            log.error("could not mirror display $displayId", e)
            exitProcess(1)
        }
    }

    // Up to Android 13.
    private fun initSurfaceControlDisplay() {
        //must be done on the main thread
        // Support  Android 12 (preview),and resolve black screen problem
        val secure = Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Build.VERSION.SDK_INT == Build.VERSION_CODES.R && "S" != Build.VERSION.CODENAME
        display = SurfaceControl.createDisplay("minicap", secure)
        //initialise the surface to get the display in the ImageReader
        SurfaceControl.openTransaction()
        try {
            SurfaceControl.setDisplaySurface(display, getImageReader().surface)
            SurfaceControl.setDisplayProjection(display, 0, Rect(0, 0, getScreenSize().width, getScreenSize().height), Rect(0, 0, getTargetSize().width, getTargetSize().height))
            SurfaceControl.setDisplayLayerStack(display, displayInfo.layerStack)
        } finally {
            SurfaceControl.closeTransaction()
        }
    }

    // Android 14 and later.
    private fun initVirtualDisplay() {
        // The virtual display has the size of the ImageReader, and the mirrored display is
        // scaled into it.
        virtualDisplay = DisplayManager.create().createVirtualDisplay(
            "minicap", getTargetSize().width, getTargetSize().height, displayId, getImageReader().surface
        )
    }

    private fun initSurface() {
        initSurface(this)
    }
}
