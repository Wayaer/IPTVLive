package com.iptv.live.player.mp2

import androidx.media3.decoder.DecoderException

/** MP2 软解异常，包一层只为满足 media3 的泛型约束 */
class Mp2DecoderException : DecoderException {
    constructor(message: String) : super(message)
    constructor(cause: Throwable) : super(cause)
    constructor(message: String, cause: Throwable?) : super(message, cause)
}
