package com.example.sensactphone

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.*

/** Native Android Views: no Compose or extra UI dependencies. */
object Ui {
    val navy = Color.rgb(20, 42, 65)
    val teal = Color.rgb(0, 112, 100)
    val red = Color.rgb(170, 40, 52)
    val amber = Color.rgb(156, 96, 0)
    val muted = Color.rgb(75, 89, 103)
    val background = Color.rgb(242, 246, 249)
    val border = Color.rgb(216, 226, 234)

    fun dp(c: Context, n: Int) = (n * c.resources.displayMetrics.density).toInt()

    fun shape(c: Context, color: Int, borderColor: Int? = null, radius: Int = 16) =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(c, radius).toFloat()
            if (borderColor != null) setStroke(dp(c, 1), borderColor)
        }

    fun root(activity: Activity, fixedHeader: LinearLayout? = null): LinearLayout {
        activity.window.statusBarColor = navy
        activity.window.navigationBarColor = navy

        val scroll = ScrollView(activity).apply {
            setBackgroundColor(Ui.background)
            isFillViewport = true
            fitsSystemWindows = fixedHeader == null
        }

        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(activity, 18), dp(activity, 18), dp(activity, 18), dp(activity, 28))
        }

        scroll.addView(column, ViewGroup.LayoutParams(-1, -2))
        if (fixedHeader == null) {
            activity.setContentView(scroll)
        } else {
            activity.setContentView(LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                fitsSystemWindows = true
                setBackgroundColor(Ui.background)
                addView(fixedHeader, LinearLayout.LayoutParams(-1, -2))
                addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
            })
        }
        return column
    }

    fun text(
        parent: LinearLayout,
        value: String,
        size: Float = 17f,
        bold: Boolean = false,
        color: Int = navy
    ): TextView {
        return TextView(parent.context).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            setLineSpacing(0f, 1.08f)
            setPadding(0, dp(context, 5), 0, dp(context, 8))
            parent.addView(this, LinearLayout.LayoutParams(-1, -2))
        }
    }

    fun centeredText(
        parent: LinearLayout,
        value: String,
        size: Float = 20f,
        bold: Boolean = false,
        color: Int = navy
    ): TextView = text(parent, value, size, bold, color).apply {
        gravity = Gravity.CENTER
        textAlignment = android.view.View.TEXT_ALIGNMENT_CENTER
    }

    fun card(parent: LinearLayout): LinearLayout = LinearLayout(parent.context).apply {
        orientation = LinearLayout.VERTICAL
        background = shape(context, Color.WHITE, border)
        setPadding(dp(context, 18), dp(context, 16), dp(context, 18), dp(context, 18))
        val p = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(context, 14) }
        parent.addView(this, p)
    }

    fun button(
        parent: LinearLayout,
        title: String,
        color: Int = navy,
        action: () -> Unit
    ): Button = Button(parent.context).apply {
        text = title
        isAllCaps = false
        textSize = 19f
        setTextColor(Color.WHITE)
        setTypeface(typeface, Typeface.BOLD)
        minHeight = dp(context, 68)
        setPadding(dp(context, 14), dp(context, 14), dp(context, 14), dp(context, 14))
        background = shape(context, color)
        contentDescription = title
        val p = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(context, 11) }
        parent.addView(this, p)
        setOnClickListener { action() }
    }

    /** Extra-large action for controls the patient may need to touch directly. */
    fun patientButton(
        parent: LinearLayout,
        title: String,
        color: Int = navy,
        action: () -> Unit
    ): Button = Button(parent.context).apply {
        text = title
        isAllCaps = false
        textSize = 22f
        setTextColor(Color.WHITE)
        setTypeface(typeface, Typeface.BOLD)
        minHeight = dp(context, 88)
        gravity = Gravity.CENTER
        setPadding(dp(context, 16), dp(context, 18), dp(context, 16), dp(context, 18))
        background = shape(context, color, radius = 18)
        contentDescription = title
        val p = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(context, 13) }
        parent.addView(this, p)
        setOnClickListener { action() }
    }

    fun setButtonColor(button: Button, color: Int) {
        button.background = shape(button.context, color, radius = 18)
    }

    /** Keep both actions on one row when vertical space is limited. */
    fun primaryGroup(parent: LinearLayout): LinearLayout {
        val config = parent.resources.configuration
        return if (config.screenHeightDp < 420 || config.screenWidthDp > config.screenHeightDp) {
            row(parent)
        } else {
            parent
        }
    }

    fun primaryButton(
        parent: LinearLayout,
        title: String,
        color: Int,
        action: () -> Unit
    ): Button = patientButton(parent, title, color, action).apply {
        textSize = 28f
        minHeight = dp(context, 108)
        background = RippleDrawable(
            ColorStateList.valueOf(0x38FFFFFF),
            shape(context, color, radius = 18),
            null
        )
        val params = layoutParams as LinearLayout.LayoutParams
        params.topMargin = dp(context, 8)
        if (parent.orientation == LinearLayout.HORIZONTAL) {
            val heightDp = (resources.configuration.screenHeightDp * 38 / 100).coerceIn(56, 108)
            params.width = 0
            params.weight = 1f
            params.height = dp(context, heightDp)
            if (parent.indexOfChild(this) > 0) params.marginStart = dp(context, 12)
            minHeight = params.height
            setPadding(dp(context, 6), dp(context, 4), dp(context, 6), dp(context, 4))
            maxLines = 2
            setAutoSizeTextTypeUniformWithConfiguration(
                dp(context, 14), textSize.toInt(), 1, TypedValue.COMPLEX_UNIT_PX
            )
        }
    }

    /** A stable touch target with a label fitted to the available width. */
    fun largeAction(
        parent: LinearLayout,
        title: String,
        color: Int,
        heightDp: Int,
        topDp: Int,
        maxSp: Int = 34,
        lines: Int = 1,
        action: () -> Unit
    ): Button = primaryButton(parent, title, color, action).apply {
        val params = layoutParams as LinearLayout.LayoutParams
        params.height = dp(context, heightDp)
        params.topMargin = dp(context, topDp)
        minHeight = params.height
        setPadding(dp(context, 6), 0, dp(context, 6), 0)
        maxLines = lines
        setAutoSizeTextTypeUniformWithConfiguration(14, maxSp, 1, TypedValue.COMPLEX_UNIT_SP)
    }

    fun compactButton(
        parent: LinearLayout,
        title: String,
        color: Int = navy,
        action: () -> Unit
    ): Button = button(parent, title, color, action).apply {
        textSize = 17f
        minHeight = dp(context, 52)
        setPadding(dp(context, 12), dp(context, 8), dp(context, 12), dp(context, 8))
        (layoutParams as LinearLayout.LayoutParams).topMargin = dp(context, 8)
    }

    fun row(parent: LinearLayout) = LinearLayout(parent.context).apply {
        orientation = LinearLayout.HORIZONTAL
        parent.addView(this, LinearLayout.LayoutParams(-1, -2))
    }

    fun smallButton(parent: LinearLayout, title: String, action: () -> Unit) =
        Button(parent.context).apply {
            text = title
            isAllCaps = false
            textSize = 16f
            setTypeface(typeface, Typeface.BOLD)
            minHeight = dp(context, 56)
            contentDescription = title
            val p = LinearLayout.LayoutParams(0, -2, 1f).apply {
                marginStart = dp(context, 2)
                marginEnd = dp(context, 2)
            }
            parent.addView(this, p)
            setOnClickListener { action() }
        }

    fun notice(parent: LinearLayout, value: String) = text(parent, value, 16f, false, muted)

    fun instruction(parent: LinearLayout, title: String, detail: String) {
        val box = LinearLayout(parent.context).apply {
            orientation = LinearLayout.VERTICAL
            background = shape(context, Color.rgb(247, 250, 252), border, 12)
            setPadding(dp(context, 14), dp(context, 12), dp(context, 14), dp(context, 12))
        }
        parent.addView(
            box,
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(parent.context, 9) }
        )
        text(box, title, 19f, true, navy)
        text(box, detail, 17f, false, muted)
    }
}
