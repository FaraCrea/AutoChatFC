package com.autoresponder.fb.ui

import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.content.ContextCompat
import com.autoresponder.fb.R
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.switchmaterial.SwitchMaterial
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout

/**
 * Shared look for the programmatically built "card" pages (AI page, Stok & Info Produk): cards, fields,
 * buttons, info icons, snackbars and result dialogs. A page sets [root], [bottomBar] and [progress].
 */
abstract class CardPageActivity : LockProtectedActivity() {

    protected lateinit var root: CoordinatorLayout
    protected lateinit var bottomBar: View
    protected lateinit var progress: LinearProgressIndicator

    // True once the user changed anything on the page; only then is leaving the page an autosave.
    protected var dirty = false

    // ---------- feedback helpers ----------

    /** Short confirmation: shows briefly and goes away on its own (errors stay a little longer). */
    protected fun snack(message: String, error: Boolean = false) {
        Snackbar.make(root, message, if (error) 7000 else 3000).apply {
            anchorView = bottomBar
            setActionTextColor(color(R.color.accent))
            if (error) setAction("Tutup") { }
            show()
        }
    }

    /** Long result or explanation: readable dialog the user closes deliberately. */
    /** [copyable] adds a "Salin" button and makes the text selectable (long listings, e.g. the whole stock). */
    protected fun showDialog(title: String, message: String, copyable: Boolean = false) {
        val body = TextView(this).apply {
            text = message
            textSize = if (copyable) 13f else 15f
            setTextColor(color(R.color.text_primary))
            setLineSpacing(dp(3).toFloat(), 1f)
            setPadding(dp(24), dp(8), dp(24), dp(8))
            if (copyable) setTextIsSelectable(true)
        }
        val builder = AlertDialog.Builder(this)
            .setTitle(title)
            .setView(ScrollView(this).apply { addView(body) })
            .setPositiveButton("Mengerti", null)
        if (copyable) {
            builder.setNeutralButton("Salin") { _, _ ->
                (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                    .setPrimaryClip(android.content.ClipData.newPlainText(title, message))
                snack("Disalin")
            }
        }
        builder.show()
    }

    protected fun setBusy(busy: Boolean) {
        progress.visibility = if (busy) View.VISIBLE else View.INVISIBLE
    }

    // ---------- view helpers ----------

    protected fun switchOf(label: String, checked: Boolean) = SwitchMaterial(this).apply {
        text = label
        setTextColor(color(R.color.text_primary))
        isChecked = checked
        setPadding(0, dp(4), 0, dp(4))
    }

    /**
     * Every switch goes through here: the switch takes the free width and an info icon always sits at the right
     * end, so all switches on a page line up on the same right edge.
     */
    protected fun switchRow(sw: SwitchMaterial, infoTitle: String, infoMessage: String): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        sw.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        addView(sw)
        addView(infoIcon(infoTitle, infoMessage))
    }

    protected fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    protected fun color(id: Int): Int = ContextCompat.getColor(this, id)

    protected fun rounded(fill: Int, stroke: Int, radiusDp: Int) = GradientDrawable().apply {
        setColor(fill)
        setStroke(dp(1), stroke)
        cornerRadius = dp(radiusDp).toFloat()
    }

    /**
     * Small circled "i" (16dp). It sits in a larger invisible touch area whose extra height is cancelled
     * by negative margins, so adding an icon never makes a row taller than it already was.
     */
    protected fun infoIcon(title: String, message: String): View {
        val glyph = TextView(this).apply {
            text = "i"
            textSize = 10f
            gravity = Gravity.CENTER
            includeFontPadding = false
            setTypeface(typeface, Typeface.BOLD_ITALIC)
            setTextColor(color(R.color.accent))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setStroke(dp(1), color(R.color.accent))
            }
        }
        return android.widget.FrameLayout(this).apply {
            contentDescription = "Info: $title"
            isClickable = true
            isFocusable = true
            addView(glyph, android.widget.FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER))
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply {
                marginStart = dp(2)
                topMargin = -dp(9)
                bottomMargin = -dp(9)
            }
            setOnClickListener { showDialog(title, message) }
        }
    }

    /** A titled card with an optional "i" icon next to the title; [body] adds the card's content. */
    protected fun card(
        title: String,
        subtitle: String,
        infoTitle: String?,
        infoMessage: String?,
        collapsible: Boolean = false,
        startCollapsed: Boolean = false,
        onSubtitle: ((TextView) -> Unit)? = null,
        body: (LinearLayout) -> Unit
    ): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(color(R.color.surface), color(R.color.divider), 14)
            setPadding(dp(16), dp(14), dp(16), dp(16))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
        val holder = if (collapsible) LinearLayout(this).apply { orientation = LinearLayout.VERTICAL } else card
        val chevron = TextView(this).apply {
            textSize = 16f
            setTextColor(color(R.color.field_hint))
            setPadding(dp(8), 0, 0, 0)
        }
        fun applyCollapsed(collapsed: Boolean) {
            holder.visibility = if (collapsed) View.GONE else View.VISIBLE
            chevron.text = if (collapsed) "▸" else "▾"
        }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(this@CardPageActivity).apply {
                text = title
                textSize = 16f
                setTextColor(color(R.color.accent))
                setTypeface(typeface, Typeface.BOLD)
            })
            if (infoTitle != null && infoMessage != null) addView(infoIcon(infoTitle, infoMessage))
            if (collapsible) {
                // Pushes the arrow to the far right; the whole title row toggles the body.
                addView(View(this@CardPageActivity), LinearLayout.LayoutParams(0, 1, 1f))
                addView(chevron)
                setOnClickListener { applyCollapsed(holder.visibility == View.VISIBLE) }
            }
        }
        card.addView(titleRow)
        val subtitleView = TextView(this).apply {
            text = subtitle
            textSize = 12f
            setTextColor(color(R.color.field_hint))
            setPadding(0, dp(2), 0, dp(4))
        }
        card.addView(subtitleView)
        onSubtitle?.invoke(subtitleView)
        if (collapsible) {
            card.addView(holder)
            applyCollapsed(startCollapsed)
        }
        body(holder)
        return card
    }

    protected fun label(t: String) = TextView(this).apply {
        text = t
        textSize = 13f
        setTextColor(color(R.color.text_primary))
        setPadding(0, dp(8), 0, dp(4))
    }

    protected fun labelWithInfo(t: String, infoTitle: String, infoMessage: String) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(8), 0, dp(4))
        addView(TextView(this@CardPageActivity).apply {
            text = t
            textSize = 13f
            setTextColor(color(R.color.text_primary))
        })
        addView(infoIcon(infoTitle, infoMessage))
    }

    protected fun platformChip(name: String, checked: Boolean) = Chip(this).apply {
        text = name
        isCheckable = true
        isChecked = checked
        isCheckedIconVisible = false
        isCloseIconVisible = false
        textSize = 12f
        chipStartPadding = dp(2).toFloat()
        chipEndPadding = dp(2).toFloat()
        textStartPadding = dp(2).toFloat()
        textEndPadding = dp(2).toFloat()
        textAlignment = View.TEXT_ALIGNMENT_CENTER
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        chipBackgroundColor = ColorStateList(states, intArrayOf(color(R.color.accent), color(R.color.field_input_background)))
        setTextColor(ColorStateList(states, intArrayOf(color(R.color.button_text), color(R.color.text_primary))))
        chipStrokeColor = ColorStateList.valueOf(color(R.color.divider))
        chipStrokeWidth = dp(1).toFloat()
    }

    /** A row of equal-width chips where exactly one is selected (the simulator's platform / order pickers). */
    protected fun chipRow(items: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit): View {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val chips = LinkedHashMap<String, Chip>()
        items.forEach { (id, name) ->
            val chip = platformChip(name, id == selected)
            chips[id] = chip
            chip.setOnClickListener {
                chips.forEach { (otherId, other) -> other.isChecked = otherId == id }
                onSelect(id)
            }
            row.addView(chip, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
        }
        return row
    }

    protected fun orderRadio(label: String, checked: Boolean) = com.google.android.material.radiobutton.MaterialRadioButton(this).apply {
        id = View.generateViewId()
        text = label
        isChecked = checked
        setTextColor(color(R.color.text_primary))
        buttonTintList = ColorStateList.valueOf(color(R.color.accent))
    }

    protected fun field(hint: String, value: String, multiline: Boolean): TextInputEditText {
        val layout = LayoutInflater.from(this).inflate(R.layout.view_ai_field, null, false) as TextInputLayout
        layout.hint = hint
        val edit = layout.findViewById<TextInputEditText>(R.id.aiEdit)
        // ROOT CAUSE of "every field shows the passphrase after Restore": all fields come from the same layout
        // and so shared ONE view id (aiEdit); on recreate() Android restores saved text by id, handing every
        // field the same text. Unique ids + no saved state (values always come from settings) fix it.
        edit.id = View.generateViewId()
        edit.isSaveEnabled = false
        layout.isSaveEnabled = false
        edit.setText(value)
        edit.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) { dirty = true }
        })
        if (multiline) {
            edit.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            edit.minLines = 2
            edit.maxLines = 8
            edit.gravity = Gravity.TOP or Gravity.START
        }
        return edit
    }

    protected fun TextInputEditText.parentLayout(): View = parent.parent as View

    /** Hides a secret (passphrase, API key) behind dots with an eye icon to show it. Used to be
     * plain text, readable by anyone looking over the user's shoulder. */
    protected fun TextInputEditText.asSecret(): TextInputEditText {
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        (parent.parent as? TextInputLayout)?.endIconMode = TextInputLayout.END_ICON_PASSWORD_TOGGLE
        return this
    }

    protected fun outlinedButton(label: String, onClick: (View) -> Unit) =
        MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = label
            setTextColor(color(R.color.accent))
            strokeColor = ColorStateList.valueOf(color(R.color.accent))
            strokeWidth = dp(1)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
            setOnClickListener(onClick)
        }

    protected fun filledButton(label: String, onClick: (View) -> Unit) = MaterialButton(this).apply {
        text = label
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(12) }
        setOnClickListener(onClick)
    }
}
