package com.camperhub.app.server

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

internal fun createQrCode(text: String): BitMatrix =
    MultiFormatWriter().encode(
        text, BarcodeFormat.QR_CODE, 600, 600,
        mapOf(EncodeHintType.MARGIN to 4, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M)
    )
