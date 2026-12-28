package mx.jorge.cornucopia.reloj

import android.content.Context
import android.graphics.BitmapFactory
import androidx.concurrent.futures.CallbackToFutureAdapter
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders.argb
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.DimensionBuilders.sp
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.ListenableFuture

/** 5 · MOSAICO (deslizando desde la carátula): la última etiqueta, REPETIR y CATÁLOGO. */
class UltimaTile : TileService() {

    override fun onTileRequest(requestParams: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> =
        CallbackToFutureAdapter.getFuture<TileBuilders.Tile> { completer ->
            completer.set(Mosaico.tile(this))
            "mosaico"
        }

    override fun onTileResourcesRequest(
        requestParams: RequestBuilders.ResourcesRequest,
    ): ListenableFuture<ResourceBuilders.Resources> =
        CallbackToFutureAdapter.getFuture<ResourceBuilders.Resources> { completer ->
            completer.set(Mosaico.resources(this))
            "recursos"
        }
}

object Mosaico {
    const val IMAGE = "ultima"
    private const val LABEL_DP = 132f

    fun version(context: Context): String {
        val info = Ultima.load(context)
        return "${info?.hora ?: 0}-${Ultima.imageFile(context).length()}"
    }

    fun tile(context: Context): TileBuilders.Tile = TileBuilders.Tile.Builder()
        .setResourcesVersion(version(context))
        .setTileTimeline(TimelineBuilders.Timeline.fromLayoutElement(root(context)))
        .build()

    fun layout(context: Context): LayoutElementBuilders.Layout =
        LayoutElementBuilders.Layout.Builder().setRoot(root(context)).build()

    fun resources(context: Context): ResourceBuilders.Resources {
        val builder = ResourceBuilders.Resources.Builder().setVersion(version(context))
        val file = Ultima.imageFile(context)
        if (file.exists()) {
            val bytes = file.readBytes()
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                builder.addIdToImageMapping(IMAGE, ResourceBuilders.ImageResource.Builder()
                    .setInlineResource(ResourceBuilders.InlineImageResource.Builder()
                        .setData(bytes)
                        .setWidthPx(bounds.outWidth)
                        .setHeightPx(bounds.outHeight)
                        .setFormat(ResourceBuilders.IMAGE_FORMAT_UNDEFINED)
                        .build())
                    .build())
            }
        }
        return builder.build()
    }

    fun root(context: Context): LayoutElementBuilders.LayoutElement {
        val info = Ultima.load(context)
        val column = LayoutElementBuilders.Column.Builder()
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .addContent(text("CORNUCOPIA", 14f, Ui.LAV, bold = true))
            .addContent(spacer(7f))

        val file = Ultima.imageFile(context)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        if (file.exists()) BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (info?.hay == true && bounds.outWidth > 0) {
            val height = LABEL_DP * bounds.outHeight / bounds.outWidth
            column.addContent(LayoutElementBuilders.Box.Builder()
                .setWidth(dp(LABEL_DP + 12f))
                .setHeight(dp(height + 10f))
                .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
                .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
                .setModifiers(ModifiersBuilders.Modifiers.Builder()
                    .setBackground(ModifiersBuilders.Background.Builder()
                        .setColor(argb(0xFFFFFFFF.toInt()))
                        .setCorner(ModifiersBuilders.Corner.Builder().setRadius(dp(10f)).build())
                        .build())
                    .build())
                .addContent(LayoutElementBuilders.Image.Builder()
                    .setResourceId(IMAGE)
                    .setWidth(dp(LABEL_DP))
                    .setHeight(dp(height))
                    .setContentScaleMode(LayoutElementBuilders.CONTENT_SCALE_MODE_FIT)
                    .build())
                .build())
            column.addContent(spacer(6f))
            column.addContent(text("ÚLTIMA: " + info.nombre.ifBlank { info.codigo }.uppercase(), 10f, Ui.MUTED, bold = true))
        } else {
            column.addContent(text("AÚN NO HAY IMPRESIONES", 11f, Ui.MUTED, bold = true))
        }
        column.addContent(spacer(9f))
        val row = LayoutElementBuilders.Row.Builder()
            .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
        if (info?.hay == true) {
            row.addContent(button(context, "repetir", "REPETIR", true, ImprimirActivity::class.java.name,
                ImprimirActivity.EXTRA_ACTION to ImprimirActivity.ACTION_REPEAT))
            row.addContent(LayoutElementBuilders.Spacer.Builder().setWidth(dp(6f)).build())
        }
        row.addContent(button(context, "catalogo", "CATÁLOGO", info?.hay != true, CatalogoActivity::class.java.name, null))
        column.addContent(row.build())

        return LayoutElementBuilders.Box.Builder()
            .setWidth(expand())
            .setHeight(expand())
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
            .addContent(column.build())
            .build()
    }

    private fun spacer(heightDp: Float): LayoutElementBuilders.LayoutElement =
        LayoutElementBuilders.Spacer.Builder().setHeight(dp(heightDp)).build()

    private fun text(value: String, sizeSp: Float, color: Int, bold: Boolean): LayoutElementBuilders.LayoutElement =
        LayoutElementBuilders.Text.Builder()
            .setText(value)
            .setMaxLines(1)
            .setFontStyle(LayoutElementBuilders.FontStyle.Builder()
                .setSize(sp(sizeSp))
                .setColor(argb(color))
                .setWeight(if (bold) LayoutElementBuilders.FONT_WEIGHT_BOLD else LayoutElementBuilders.FONT_WEIGHT_NORMAL)
                .build())
            .build()

    private fun button(
        context: Context, id: String, label: String, primary: Boolean, activity: String,
        extra: Pair<String, String>?,
    ): LayoutElementBuilders.LayoutElement {
        val target = ActionBuilders.AndroidActivity.Builder()
            .setPackageName(context.packageName)
            .setClassName(activity)
        if (extra != null) target.addKeyToExtraMapping(extra.first,
            ActionBuilders.AndroidStringExtra.Builder().setValue(extra.second).build())
        return LayoutElementBuilders.Box.Builder()
            .setWidth(dp(70f))
            .setHeight(dp(34f))
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
            .setModifiers(ModifiersBuilders.Modifiers.Builder()
                .setBackground(ModifiersBuilders.Background.Builder()
                    .setColor(argb(if (primary) Ui.INDIGO else Ui.SECONDARY))
                    .setCorner(ModifiersBuilders.Corner.Builder().setRadius(dp(17f)).build())
                    .build())
                .setClickable(ModifiersBuilders.Clickable.Builder()
                    .setId(id)
                    .setOnClick(ActionBuilders.LaunchAction.Builder().setAndroidActivity(target.build()).build())
                    .build())
                .build())
            .addContent(text(label, 11f, if (primary) 0xFFFFFFFF.toInt() else Ui.TEXT, bold = true))
            .build()
    }
}
