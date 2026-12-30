package com.emberdeck.emu.core

import java.nio.ByteBuffer

object NativeEmulator {
    // Libretro joypad IDs
    const val BTN_B = 0
    const val BTN_Y = 1
    const val BTN_SELECT = 2
    const val BTN_START = 3
    const val BTN_UP = 4
    const val BTN_DOWN = 5
    const val BTN_LEFT = 6
    const val BTN_RIGHT = 7
    const val BTN_A = 8
    const val BTN_X = 9
    const val BTN_L = 10
    const val BTN_R = 11
    const val BTN_L2 = 12
    const val BTN_R2 = 13
    const val BTN_L3 = 14
    const val BTN_R3 = 15

    const val ANALOG_LEFT = 0
    const val ANALOG_RIGHT = 1
    const val AXIS_X = 0
    const val AXIS_Y = 1

    const val SHADER_NEAREST = 0
    const val SHADER_LINEAR = 1
    const val SHADER_SCANLINES = 2
    const val SHADER_CRT = 3
    const val SHADER_LCD = 4
    const val SHADER_GAMEBOY = 5

    const val NETPACKET_BROADCAST = 0xFFFF

    init {
        System.loadLibrary("emberfiles") // must come first, see linked_files.cpp
        System.loadLibrary("emberdeck")
    }

    @Volatile
    var packetSendListener: ((flags: Int, clientId: Int, data: ByteArray) -> Unit)? = null

    @JvmStatic
    fun onNativePacketSend(flags: Int, clientId: Int, data: ByteArray) {
        packetSendListener?.invoke(flags, clientId, data)
    }

    /** 0 (still) to 255. Repeated about twice a second for as long as a game rumbles. Any thread. */
    @Volatile
    var rumbleListener: ((strength: Int) -> Unit)? = null

    @JvmStatic
    fun onNativeRumble(strength: Int) {
        rumbleListener?.invoke(strength)
    }

    /** GL thread. A request to RetroAchievements, to be answered with [nativeAnswerAchievementRequest]. */
    @Volatile
    var achievementRequestListener: ((request: Long, url: String, post: String) -> Unit)? = null

    @JvmStatic
    fun onAchievementRequest(request: Long, url: ByteArray, post: ByteArray) {
        achievementRequestListener?.invoke(request, url.decodeToString(), post.decodeToString())
    }

    /** GL thread. See the native Achievements::Event. */
    @Volatile
    var achievementEventListener: ((event: Int, title: String, text: String, picture: String) -> Unit)? = null

    @JvmStatic
    fun onAchievementEvent(event: Int, title: ByteArray, text: ByteArray, picture: ByteArray) {
        achievementEventListener?.invoke(event, title.decodeToString(), text.decodeToString(), picture.decodeToString())
    }

    /* GL thread only, all four */
    external fun nativeStartAchievements(user: String, token: String, romPath: String, console: Int, server: String)
    external fun nativeAnswerAchievementRequest(request: Long, status: Int, body: ByteArray)
    external fun nativeIdleAchievements()
    external fun nativeListAchievements(): ByteArray

    external fun nativeLoadGame(
        corePath: String,
        romPath: String,
        systemDir: String,
        saveDir: String,
        preferHwGl: Boolean
    ): Boolean

    external fun nativeUnload()
    external fun nativeInitGL(): Boolean
    /** Whether a developer wants Vulkan whatever the settings say, see ./dev vulkan. */
    external fun nativeWantsVulkan(): Boolean
    /** On the thread that draws, instead of nativeInitGL. Null before the surface goes away. */
    external fun nativeSetVulkanSurface(surface: android.view.Surface?): Boolean
    /** The same for a TV that shows only the picture. */
    external fun nativeSetVulkanTv(surface: android.view.Surface?, width: Int, height: Int)
    /** The graphics chip has given up, and the game can't go on. */
    external fun nativeGraphicsLost(): Boolean
    external fun nativeResizeGL(width: Int, height: Int)
    external fun nativeRunFrame()
    external fun nativeRender()
    external fun nativeDestroyGL()
    external fun nativeReset()
    /** GL thread only. Turns off all others. */
    external fun nativeSetCheats(codes: Array<String>)

    /** Overrides a core option, right away if [live], otherwise for games loaded from now on. */
    external fun nativeSetCoreOption(key: String, value: String, live: Boolean)
    /** GL thread only, once a game is loaded. */
    external fun nativeSetControllerDevice(device: Int)

    /** Which sensors a game gets if it asks for them. */
    external fun nativeAllowMotion(accelerometer: Boolean, gyroscope: Boolean)
    external fun nativeWantsMotion(): Boolean
    /** [sensor]: 0 for acceleration in g, 1 for turning in radians a second. See Motion for the axes. */
    external fun nativeSetMotion(sensor: Int, x: Float, y: Float, z: Float)
    /** Nothing is recorded while it's off. False if it can't be turned on. Not on the main thread. */
    external fun nativeSetMicrophone(on: Boolean): Boolean
    /** Whether the app has something to show when the DSi menu starts the DSi Shop, which has closed. */
    external fun nativeOfferShop(yes: Boolean)
    /** True once after the shop was started. The console is back in its menu then. */
    external fun nativeTakeShopWanted(): Boolean
    /** Which of the DSi's cameras a game takes pictures with right now: 0 is the outer one, 1 the inner one, -1 none. */
    external fun nativeWantsCamera(): Int
    /** A picture for that camera, to be turned clockwise by [turn] degrees. Always from the same thread. */
    external fun nativeShowCamera(
        camera: Int, y: ByteBuffer, u: ByteBuffer, v: ByteBuffer, width: Int, height: Int,
        yRow: Int, colorRow: Int, colorStep: Int, turn: Int
    )
    external fun nativeSetButtonState(port: Int, id: Int, pressed: Boolean)
    /** GL thread only, with another surface current: draws the frame on it, with nothing else around. */
    external fun nativeRenderAlone(width: Int, height: Int)
    external fun nativeSetAnalogState(port: Int, index: Int, axisId: Int, value: Short)
    external fun nativeSetPointerState(x: Short, y: Short, pressed: Boolean)
    external fun nativeSetShaderMode(mode: Int)
    external fun nativeSetPictureScale(scale: Int)
    external fun nativeSetFastForward(enabled: Boolean)
    /** 1 is the console's own speed. [fast] is for fast forward, where 0 is as fast as it goes. */
    external fun nativeSetSpeeds(game: Float, fast: Float)
    /** How many frames a second the screen should fit, or 0 while there is no game or it is made to run faster. */
    external fun nativeFpsToShow(): Float
    /** Since the last call: frames, microseconds the core took for all, for the slowest, and how many took too long. */
    external fun nativeTakePace(): LongArray
    /** For games loaded from now on: each option with its value after it. */
    external fun nativeSetChosenOptions(pairs: Array<String>)
    /** Right away, though many cores only look when a game starts. An empty value goes back to the usual. */
    external fun nativeChooseOption(key: String, value: String)
    /** See CoreOption.parse. */
    external fun nativeDescribeOptions(): ByteArray
    /** See ConsoleLights. */
    external fun nativeLights(): IntArray
    /** Drawing thread. */
    external fun nativeChangeDisc(path: String): Boolean
    external fun nativeSetMuted(muted: Boolean)
    external fun nativeSetAmbient(enabled: Boolean)
    /** Keeps the picture out of the top/bottom [top]/[bottom] pixels of the surface. */
    external fun nativeSetPictureInsets(top: Int, bottom: Int)
    /** The picture's [x, y, width, height] on the surface, from the top left. */
    external fun nativeGetViewport(): IntArray
    external fun nativeSetRewinding(enabled: Boolean)
    /** GL thread only. */
    external fun nativeCanRewind(): Boolean
    /** Whether the game is linked with a phone or in a room. */
    external fun nativeIsLinkActive(): Boolean
    /** GL thread only, as are the next two. Goes on in the background. */
    external fun nativeJoinRoom(name: String, host: String, port: Int, password: String)
    external fun nativeLeaveRoom()
    /** -1 if the core has no rooms, 0 outside, 1 while joining, 2 inside, and from 10 on why it ended. */
    external fun nativeRoomStatus(): Int
    /** GL thread only, as is the next. What a 3DS game waiting for a Mii wants, see MiiRequest, or null. Whoever asks has to answer. */
    external fun nativeMiiRequest(): ByteArray?
    /** The 92 bytes of the chosen Mii, or null to cancel. */
    external fun nativeAnswerMii(mii: ByteArray?)
    /** GL thread only. Returns [width, height, ARGB pixels...]. */
    external fun nativeCaptureFrame(): IntArray?

    external fun nativeSaveState(path: String): Boolean
    external fun nativeLoadState(path: String): Boolean
    external fun nativeSaveSRAM(path: String): Boolean
    external fun nativeLoadSRAM(path: String): Boolean

    external fun nativeGetLastError(): String
    /** The game has switched the console off or crashed it, and stands still. [nativeGetLastError] may say why. */
    external fun nativeHasEnded(): Boolean
    /** GL thread only, once a game is loaded: how much finer than on the console the picture really is. */
    external fun nativePictureScale(): Int
    external fun nativeGetCoreName(): String

    external fun nativeHasNetpacket(): Boolean

    /* GL thread only, all five */
    external fun nativeStartNetpacket(localClientId: Int)
    external fun nativeStopNetpacket()
    /** What the core reports, see LinkManager, or -1 if it links in its own way. */
    external fun nativeLinkStatus(): Int
    /** Frames between pressing a button and its effect. */
    external fun nativeLinkDelay(): Int
    /** The other phone's game if it's a different one, or "". Before [nativeStartNetpacket]. */
    external fun nativeSetLinkPartnerGame(path: String): Boolean

    external fun nativeOnPeerConnected(clientId: Int)
    external fun nativeOnPeerDisconnected(clientId: Int)
    external fun nativeOnNetpacketReceived(clientId: Int, data: ByteArray)
}
