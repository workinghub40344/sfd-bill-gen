package com.sukhdevdabha.billing

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.google.android.material.button.MaterialButton

object UiDialogs {

    private fun dp(activity: Activity, v: Int): Int {
        return (v * activity.resources.displayMetrics.density).toInt()
    }

    fun roundedCardBg(
        activity: Activity,
        fillHex: String = "#FFFFFF",
        strokeHex: String? = null,
        radiusDp: Int = 20
    ): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(fillHex))
            cornerRadius = dp(activity, radiusDp).toFloat()
            if (strokeHex != null) setStroke(dp(activity, 1), Color.parseColor(strokeHex))
        }
    }

    fun wrapModal(activity: Activity, content: View, cancelable: Boolean = true): AlertDialog {
        val dlg = AlertDialog.Builder(activity)
            .setView(content)
            .setCancelable(cancelable)
            .create()
        dlg.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        return dlg
    }

    fun makePillButton(
        activity: Activity,
        text: String,
        bgColor: Int,
        textColor: Int = Color.WHITE,
        strokeColor: Int? = null,
        heightDp: Int = 46
    ): MaterialButton {
        return MaterialButton(activity).apply {
            this.text = text
            isAllCaps = false
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(textColor)
            cornerRadius = dp(activity, 12)
            insetTop = 0
            insetBottom = 0
            minimumHeight = dp(activity, heightDp)
            minHeight = dp(activity, heightDp)
            backgroundTintList = ColorStateList.valueOf(bgColor)
            if (strokeColor != null) {
                strokeWidth = dp(activity, 1)
                this.strokeColor = ColorStateList.valueOf(strokeColor)
            }
        }
    }

    fun showActionDialog(
        activity: Activity,
        icon: String,
        title: String,
        message: String,
        primaryText: String,
        primaryColor: Int,
        secondaryText: String? = null,
        secondaryColor: Int = Color.parseColor("#0F766E"),
        cancelText: String? = "Cancel",
        cancelable: Boolean = true,
        onCancel: (() -> Unit)? = null,
        onSecondary: (() -> Unit)? = null,
        onPrimary: () -> Unit
    ): AlertDialog {
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedCardBg(activity, "#FFFFFF", "#E2E8F0", 20)
            setPadding(dp(activity, 20), dp(activity, 20), dp(activity, 20), dp(activity, 18))
        }

        val headerRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val iconBadge = TextView(activity).apply {
            text = icon
            textSize = 20f
            gravity = Gravity.CENTER
            background = roundedCardBg(activity, "#F1F5F9", null, 12)
            layoutParams = LinearLayout.LayoutParams(dp(activity, 42), dp(activity, 42)).apply {
                marginEnd = dp(activity, 12)
            }
        }
        val tvTitle = TextView(activity).apply {
            text = title
            setTextColor(Color.parseColor("#0F172A"))
            textSize = 17f
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        headerRow.addView(iconBadge)
        headerRow.addView(tvTitle)
        card.addView(headerRow)

        val tvMsg = TextView(activity).apply {
            text = message
            setTextColor(Color.parseColor("#475569"))
            textSize = 14f
            setLineSpacing(dp(activity, 3).toFloat(), 1f)
            setPadding(0, dp(activity, 12), 0, dp(activity, 16))
        }
        card.addView(tvMsg)

        val dlg = wrapModal(activity, card, cancelable)

        if (!cancelable && onCancel == null) {
            dlg.setCanceledOnTouchOutside(false)
        } else if (onCancel != null) {
            dlg.setOnCancelListener { onCancel() }
        }

        if (!secondaryText.isNullOrBlank() && onSecondary != null) {
            val secBtn = makePillButton(
                activity = activity,
                text = secondaryText,
                bgColor = secondaryColor,
                textColor = Color.WHITE
            ).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(activity, 46)
                ).apply { bottomMargin = dp(activity, 8) }
                setOnClickListener {
                    dlg.dismiss()
                    onSecondary()
                }
            }
            card.addView(secBtn)
        }

        val btnRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        if (!cancelText.isNullOrBlank()) {
            val btnCancel = makePillButton(
                activity = activity,
                text = cancelText,
                bgColor = Color.parseColor("#F8FAFC"),
                textColor = Color.parseColor("#475569"),
                strokeColor = Color.parseColor("#CBD5E1")
            ).apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(activity, 46), 0.9f).apply {
                    marginEnd = dp(activity, 8)
                }
                setOnClickListener {
                    dlg.dismiss()
                    onCancel?.invoke()
                }
            }
            btnRow.addView(btnCancel)
        }

        val btnPrimary = makePillButton(
            activity = activity,
            text = primaryText,
            bgColor = primaryColor,
            textColor = Color.WHITE
        ).apply {
            layoutParams = LinearLayout.LayoutParams(
                if (cancelText.isNullOrBlank()) ViewGroup.LayoutParams.MATCH_PARENT else 0,
                dp(activity, 46),
                1.2f
            )
            setOnClickListener {
                dlg.dismiss()
                onPrimary()
            }
        }
        btnRow.addView(btnPrimary)
        card.addView(btnRow)

        dlg.show()
        return dlg
    }

    fun showChoiceDialog(
        activity: Activity,
        icon: String,
        title: String,
        choices: List<Triple<String, String, String>>,
        onPick: (Int) -> Unit
    ) {
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedCardBg(activity, "#FFFFFF", "#E2E8F0", 20)
            setPadding(dp(activity, 20), dp(activity, 18), dp(activity, 20), dp(activity, 16))
        }

        card.addView(TextView(activity).apply {
            text = "$icon  $title"
            setTextColor(Color.parseColor("#0F172A"))
            textSize = 17f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, 0, 0, dp(activity, 12))
        })

        val dlg = wrapModal(activity, card, true)

        choices.forEachIndexed { idx, (label, bgHex, fgHex) ->
            val btn = makePillButton(
                activity = activity,
                text = label,
                bgColor = Color.parseColor(bgHex),
                textColor = Color.parseColor(fgHex),
                strokeColor = Color.parseColor("#E2E8F0"),
                heightDp = 48
            ).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(activity, 48)
                ).apply { bottomMargin = dp(activity, 8) }
                setOnClickListener {
                    dlg.dismiss()
                    onPick(idx)
                }
            }
            card.addView(btn)
        }

        val btnClose = makePillButton(
            activity = activity,
            text = "Cancel",
            bgColor = Color.parseColor("#F8FAFC"),
            textColor = Color.parseColor("#64748B"),
            strokeColor = Color.parseColor("#CBD5E1"),
            heightDp = 44
        ).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(activity, 44)
            ).apply { topMargin = dp(activity, 2) }
            setOnClickListener { dlg.dismiss() }
        }
        card.addView(btnClose)
        dlg.show()
    }
}
