package com.wanderstest3.pojarush.horizon

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.wanderstest3.pojarush.Donor
import com.wanderstest3.pojarush.Donors
import com.wanderstest3.pojarush.EditorBackgroundView
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.SkinData
import com.wanderstest3.pojarush.Ticks
import androidx.compose.ui.graphics.toArgb
import com.wanderstest3.pojarush.controls.ControlSettings
import com.wanderstest3.pojarush.controls.Games
import com.wanderstest3.pojarush.ui.SkinPainter
import com.wanderstest3.pojarush.ui.preciseAccent

/** [onCancel] ends the game before it opens. */
class LoadingCover(context: Context, onCancel: () -> Unit) : FrameLayout(context) {
    private val handler = Handler(Looper.getMainLooper())
    private val started = SystemClock.uptimeMillis()
    private val status: TextView
    private var done = false
    private val donors: List<Pair<Donor, SkinData>> = runCatching {
        Donors.active().mapNotNull { donor ->
            val bitmap = BitmapFactory.decodeFile(Donors.skinFile(donor).absolutePath, BitmapFactory.Options().apply { inScaled = false })
            bitmap?.let { donor to SkinData(it, null, donor.slim) }
        }
    }.getOrDefault(emptyList())
    private var shown = 0
    private var card: DonorCard? = null
    private var lastSwap = started
    private var lastTick = started
    /** The time mods took to compile, which doesn't count as the game being slow. */
    private var compiling = 0L

    init {
        isFocusable = true
        isClickable = true
        setBackgroundColor(Color.BLACK)
        addView(EditorBackgroundView(context, interactive = true), LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        val dp = resources.displayMetrics.density
        val font = runCatching { com.wanderstest3.pojarush.ui.launcherTypeface(context) }.getOrNull()
        val accent = preciseAccent(androidx.compose.ui.graphics.Color(ControlSettings(context).accentColor)).toArgb()
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding((16 * dp).toInt(), (10 * dp).toInt(), (16 * dp).toInt(), (12 * dp).toInt())
            background = GradientDrawable().apply {
                cornerRadius = 12 * dp
                setColor(Color.argb(150, 0, 0, 0))
                setStroke((1 * dp).toInt().coerceAtLeast(1), accent)
            }
        }
        status = TextView(context).apply {
            text = context.getString(R.string.loading_game)
            setTextColor(Color.argb(220, 255, 255, 255))
            textSize = 12f
            typeface = font ?: Typeface.DEFAULT
            gravity = Gravity.CENTER
        }
        if (donors.isEmpty()) {
            column.addView(ImageView(context).apply {
                setImageResource(R.mipmap.ic_launcher)
            }, LinearLayout.LayoutParams((40 * dp).toInt(), (40 * dp).toInt()))
            column.addView(TextView(context).apply {
                text = context.getString(R.string.app_name)
                setTextColor(Color.WHITE)
                textSize = 15f
                typeface = font ?: Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(0, (6 * dp).toInt(), 0, (2 * dp).toInt())
            })
            column.addView(status)
        } else {
            val donorCard = DonorCard(context, dp, font)
            card = donorCard
            column.addView(donorCard.root)
            donorCard.show(donors[0])
            status.visibility = View.GONE
            status.setPadding(0, (4 * dp).toInt(), 0, 0)
            column.addView(status)
        }
        column.addView(Bar(context, accent), LinearLayout.LayoutParams(if (donors.isEmpty()) (150 * dp).toInt() else ViewGroup.LayoutParams.MATCH_PARENT, (4 * dp).toInt()).apply {
            topMargin = (10 * dp).toInt()
        })
        addView(column, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            topMargin = (16 * dp).toInt()
        })
        addView(TextView(context).apply {
            text = context.getString(R.string.cancel_opening)
            setTextColor(Color.WHITE)
            textSize = 12f
            typeface = font ?: Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding((14 * dp).toInt(), (9 * dp).toInt(), (14 * dp).toInt(), (9 * dp).toInt())
            background = GradientDrawable().apply {
                cornerRadius = 12 * dp
                setColor(Color.argb(170, 0, 0, 0))
                setStroke((1 * dp).toInt().coerceAtLeast(1), accent)
            }
            setOnClickListener {
                isEnabled = false
                onCancel()
            }
        }, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.START).apply {
            leftMargin = (16 * dp).toInt()
            bottomMargin = (16 * dp).toInt()
        })
    }

    fun start(onReady: () -> Unit) {
        val tick = object : Runnable {
            override fun run() {
                if (done) return
                val now = SystemClock.uptimeMillis()
                val mod = Games.link.compilingMod()
                if (mod != null) compiling += now - lastTick
                lastTick = now
                val elapsed = now - started - compiling
                if (Games.link.isReady() || elapsed > MAX_WAIT_MS) {
                    done = true
                    (parent as? ViewGroup)?.removeView(this@LoadingCover)
                    onReady()
                    return
                }
                val text = when {
                    mod != null && mod != "std" -> context.getString(R.string.loading_mod, mod.replace('_', ' '))
                    elapsed > SLOW_MS -> context.getString(R.string.loading_game_slow)
                    else -> null
                }
                if (text != null) {
                    if (status.text.toString() != text) status.text = text
                    status.visibility = View.VISIBLE
                }
                if (donors.size > 1 && now - lastSwap > SWAP_MS) {
                    lastSwap = now
                    shown = (shown + 1) % donors.size
                    card?.swap(donors[shown])
                }
                handler.postDelayed(this, POLL_MS)
            }
        }
        handler.post(tick)
    }

    override fun onDetachedFromWindow() {
        done = true
        handler.removeCallbacksAndMessages(null)
        super.onDetachedFromWindow()
    }

    private class DonorCard(context: Context, dp: Float, font: Typeface?) {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        private val skin = SkinTurntable(context)
        private val name = TextView(context).apply {
            setTextColor(Color.WHITE)
            textSize = 12f
            typeface = font ?: Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        private val amount = TextView(context).apply {
            setTextColor(Color.rgb(0x58, 0xD6, 0x8D))
            textSize = 9f
            typeface = font ?: Typeface.DEFAULT_BOLD
            maxLines = 1
            setPadding(0, (1 * dp).toInt(), 0, (3 * dp).toInt())
        }
        private val message = TextView(context).apply {
            setTextColor(Color.argb(235, 255, 255, 255))
            textSize = 10f
            typeface = font ?: Typeface.create(Typeface.DEFAULT, Typeface.ITALIC)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = (180 * dp).toInt()
        }
        private val days = TextView(context).apply {
            setTextColor(Color.argb(170, 255, 255, 255))
            textSize = 8f
            typeface = font ?: Typeface.DEFAULT
            maxLines = 1
            setPadding(0, (2 * dp).toInt(), 0, 0)
        }

        init {
            root.addView(skin, LinearLayout.LayoutParams((48 * dp).toInt(), (66 * dp).toInt()))
            val texts = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((10 * dp).toInt(), 0, (4 * dp).toInt(), 0)
                addView(name)
                addView(amount)
                addView(message)
                addView(days)
            }
            root.addView(texts, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        fun show(entry: Pair<Donor, SkinData>) {
            val (donor, data) = entry
            skin.data = data
            name.text = donor.name
            val money = donor.money(root.context)
            amount.text = root.context.getString(R.string.loading_donor_amount, money)
            amount.visibility = if (money.isNotEmpty()) View.VISIBLE else View.GONE
            message.text = donor.message
            days.text = root.context.getString(R.string.donor_days_left, donor.daysLeft())
        }

        fun swap(entry: Pair<Donor, SkinData>) {
            root.animate().alpha(0f).setDuration(250).withEndAction {
                show(entry)
                root.animate().alpha(1f).setDuration(250).start()
            }.start()
        }
    }

    private class SkinTurntable(context: Context) : View(context) {
        private val painter = SkinPainter()
        private val begin = SystemClock.uptimeMillis()
        var data: SkinData? = null
            set(value) {
                field = value
                invalidate()
            }

        override fun onDraw(canvas: Canvas) {
            val skin = data ?: return
            val seconds = (SystemClock.uptimeMillis() - begin) / 1000f
            painter.draw(canvas, width.toFloat(), height.toFloat(), skin, 25f + seconds * 37.5f, seconds * 20f)
            if (isAttachedToWindow) postInvalidateDelayed(Ticks.wait(Ticks.SKIN))
        }
    }

    /** That something is going on: Android's own bar moves on every picture the screen shows. */
    private class Bar(context: Context, private val accent: Int) : View(context) {
        private val paint = Paint()

        /** As wide as what it is under, which it doesn't make any wider. */
        override fun onMeasure(widthSpec: Int, heightSpec: Int) =
            setMeasuredDimension(if (MeasureSpec.getMode(widthSpec) == MeasureSpec.EXACTLY) MeasureSpec.getSize(widthSpec) else 0, MeasureSpec.getSize(heightSpec))

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            paint.color = Color.argb(50, 255, 255, 255)
            canvas.drawRect(0f, 0f, w, h, paint)
            paint.color = accent
            val part = w * 0.3f
            val left = (w + part) * (SystemClock.uptimeMillis() % BAR_MS) / BAR_MS - part
            canvas.drawRect(left.coerceAtLeast(0f), 0f, (left + part).coerceAtMost(w), h, paint)
            if (isAttachedToWindow) postInvalidateDelayed(Ticks.wait(Ticks.DRIFT))
        }
    }

    private companion object {
        const val POLL_MS = 50L
        const val SLOW_MS = 25_000L
        const val MAX_WAIT_MS = 180_000L
        const val SWAP_MS = 7_000L
        const val BAR_MS = 1_800L
    }
}
