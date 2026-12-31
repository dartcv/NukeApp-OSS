package io.github.nuke.oss.feature.chat

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import io.github.nuke.oss.feature.common.dp
import io.github.nuke.oss.i18n.R
import io.github.nuke.oss.i18n.Strings

/**
 * The "+1" in a ring beside a bubble, on the side with room: left of the user's own messages, right of the others. It is moved there
 * without a part in the row's layout, so that nothing of Douyin's moves. [bubble] tells where that is in the row; the mark is
 * not seen while it is null.
 */
@SuppressLint("ViewConstructor") // Only made here.
internal class RepeatMark(context: Context, private val bubble: () -> Rect?) : View(context) {
    var isOwn = false
        set(value) {
            if (field != value) post(::place)
            field = value
        }
    var onTap: () -> Unit = {}
    private var tappedAt = 0L
    private var isHeld = false

    // A half transparent grey goes with a light and a dark chat.
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = grey(0xCC) }

    init {
        tag = TAG
        contentDescription = Strings.get(R.string.notice_repeat_mark)
        background = RippleDrawable(ColorStateList.valueOf(grey(0x33)), null, GradientDrawable().apply { shape = GradientDrawable.OVAL })
        setOnClickListener { tap() }
        addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> place() }
    }

    override fun onMeasure(width: Int, height: Int) = setMeasuredDimension(dp(SIZE), dp(SIZE))

    override fun onDraw(canvas: Canvas) {
        val edge = dp(EDGE).toFloat()
        val scale = (width - 2 * edge) / 1024
        canvas.translate(edge, edge)
        canvas.scale(scale, scale)
        canvas.drawPath(SIGN, paint)
    }

    private fun tap() {
        // One press must not send two copies.
        val now = SystemClock.uptimeMillis()
        if (now - tappedAt < 800) return
        tappedAt = now
        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        animate().scaleX(1.18f).scaleY(1.18f).setDuration(90).withEndAction { animate().scaleX(1f).scaleY(1f).setDuration(90).start() }.start()
        onTap()
    }

    /** After the row, which gets another size with another message, or this was laid out. */
    fun place() {
        val row = parent as? View ?: return
        if (width == 0) return
        val at = bubble()
        visibility = if (at == null) INVISIBLE else VISIBLE
        if (at == null) return
        translationX = (beside(at.left, at.right, isOwn, width, dp(6), row.width) - left).toFloat()
        translationY = (maxOf(at.top, at.bottom - height) - top).toFloat()
    }

    /** A touch of the row, for rows that do not pass it on; true when it is for this. */
    fun takes(event: MotionEvent): Boolean {
        val x = left + translationX
        val y = top + translationY
        if (event.actionMasked == MotionEvent.ACTION_DOWN) isHeld = visibility == VISIBLE && event.x in x..x + width && event.y in y..y + height
        if (!isHeld) return false
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) isHeld = false
        val own = MotionEvent.obtain(event).apply { offsetLocation(-x, -y) }
        dispatchTouchEvent(own)
        own.recycle()
        return true
    }

    private fun grey(alpha: Int) = Color.argb(alpha, 0x80, 0x80, 0x80)

    private fun dp(value: Int): Int = context.dp(value.toFloat()).toInt()

    companion object {
        const val TAG = "nuke:repeat"

        /** To be touched; the sign is smaller by [EDGE] on every side. */
        private const val SIZE = 36
        private const val EDGE = 6

        /** In a square of 1024. One path with all outlines but the hole's clockwise, or the color would add up where parts overlap. */
        private val SIGN = Path().apply {
            addCircle(512f, 512f, 479.5f, Path.Direction.CW)
            addCircle(512f, 512f, 380.5f, Path.Direction.CCW)
            addRect(211f, 470f, 509f, 554f, Path.Direction.CW)
            addRect(318f, 363f, 402f, 661f, Path.Direction.CW)
            addRect(652.7f, 282f, 756.7f, 748.7f, Path.Direction.CW)
            moveTo(655f, 281f)
            lineTo(654f, 380.4f)
            lineTo(517f, 442f)
            lineTo(516f, 349.7f)
            close()
        }

        /** The left side of a mark next to a bubble. It stays inside the row, or it could not be touched. */
        fun beside(left: Int, right: Int, isOwn: Boolean, width: Int, gap: Int, room: Int): Int =
            (if (isOwn) left - width - gap else right + gap).coerceIn(0, maxOf(0, room - width))
    }
}
