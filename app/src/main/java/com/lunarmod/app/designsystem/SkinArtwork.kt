package com.lunarmod.app.designsystem

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.lunarmod.app.R
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private object SkinArtworkCache {
    private val bitmaps = ConcurrentHashMap<String, ImageBitmap>()

    fun get(context: Context, reference: String, cell: Int, columns: Int, rows: Int): ImageBitmap? {
        val key = "$reference#$cell/$columns/$rows"
        return bitmaps[key] ?: runCatching {
            val sheet = context.assets.open(reference).use(BitmapFactory::decodeStream) ?: return null
            try {
                require(columns > 0 && rows > 0 && sheet.width % columns == 0 && sheet.height % rows == 0)
                val width = sheet.width / columns
                val height = sheet.height / rows
                require(cell in 0 until columns * rows)
                Bitmap.createBitmap(sheet, (cell % columns) * width, (cell / columns) * height, width, height)
                    .asImageBitmap()
                    .also { bitmaps.putIfAbsent(key, it) }
            } finally { sheet.recycle() }
        }.getOrNull()
    }
}

@Composable
fun SkinArtwork(
    reference: String,
    cell: Int,
    columns: Int,
    rows: Int,
    contentDescription: String,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val bitmap by produceState<ImageBitmap?>(null, reference, cell, columns, rows) {
        value = withContext(Dispatchers.IO) { SkinArtworkCache.get(context, reference, cell, columns, rows) }
    }
    Box(
        modifier.clip(RoundedCornerShape(16.dp)).background(Color(0xFF12263A)),
    ) {
        bitmap?.let {
            Image(it, contentDescription, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
    }
}

@Composable
fun HeroPortrait(heroReference: String, portraitCell: Int, description: String, modifier: Modifier = Modifier) =
    SkinArtwork(heroReference, portraitCell, 3, 2, description, modifier)

@Composable
fun SkinPortrait(skinReference: String, skinCell: Int, description: String, modifier: Modifier = Modifier) =
    if (skinReference == "phase2/hero-skin-variants.png") {
        SkinArtwork(skinReference, skinCell, 2, 2, description, modifier)
    } else {
        SkinArtwork(skinReference, skinCell, 3, 2, description, modifier)
    }
