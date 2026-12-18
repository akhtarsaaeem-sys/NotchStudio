package com.example.customnotchdisplay

import android.content.Context
import android.transition.AutoTransition
import android.transition.TransitionManager
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * UI-only collapsible dashboard section. The first child is an inflated clickable header; all
 * XML children added to this view are treated as the expandable content. Toggling only changes
 * visibility and the chevron indicator, never any settings or engine state.
 */
class CollapsibleSectionView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : LinearLayout(context, attrs, defStyleAttr) {

    private lateinit var headerView: View
    private lateinit var indicatorView: ImageView
    private var titleText: CharSequence = ""
    private var expanded = false
    private var initialized = false

    var isExpanded: Boolean
        get() = expanded
        set(value) = setExpanded(value, animate = true)

    init {
        orientation = VERTICAL
        val a = context.obtainStyledAttributes(attrs, R.styleable.CollapsibleSectionView, defStyleAttr, 0)
        try {
            titleText = a.getString(R.styleable.CollapsibleSectionView_sectionTitle).orEmpty()
            val iconRes = a.getResourceId(R.styleable.CollapsibleSectionView_sectionIcon, 0)
            expanded = a.getBoolean(R.styleable.CollapsibleSectionView_sectionExpanded, false)

            LayoutInflater.from(context).inflate(R.layout.view_section_header, this, true)
            headerView = getChildAt(0)
            headerView.findViewById<TextView>(R.id.sectionHeaderTitle).text = titleText
            val iconView = headerView.findViewById<ImageView>(R.id.sectionHeaderIcon)
            if (iconRes != 0) {
                iconView.setImageResource(iconRes)
            } else {
                iconView.visibility = View.GONE
            }
            indicatorView = headerView.findViewById(R.id.sectionHeaderIndicator)
            headerView.setOnClickListener { isExpanded = !expanded }
        } finally {
            a.recycle()
        }
    }

    override fun onFinishInflate() {
        super.onFinishInflate()
        applyExpanded(expanded, animate = false)
        initialized = true
    }

    fun setExpanded(value: Boolean, animate: Boolean = true) {
        if (initialized && value == expanded) return
        expanded = value
        if (initialized) applyExpanded(value, animate)
    }

    private fun applyExpanded(value: Boolean, animate: Boolean) {
        if (animate) {
            // Animate the card inside the dashboard container so its height changes smoothly
            // while the sections below slide, rather than clipping at the card boundary.
            val sceneRoot = (parent?.parent as? ViewGroup) ?: (parent as? ViewGroup)
            if (sceneRoot != null) {
                TransitionManager.beginDelayedTransition(
                    sceneRoot,
                    AutoTransition().apply { duration = 180L },
                )
            }
        }
        for (index in 1 until childCount) {
            getChildAt(index).visibility = if (value) View.VISIBLE else View.GONE
        }
        if (animate) {
            indicatorView.animate()
                .rotation(if (value) 180f else 0f)
                .setDuration(180L)
                .start()
        } else {
            indicatorView.rotation = if (value) 180f else 0f
        }
        updateHeaderAccessibility()
    }

    private fun updateHeaderAccessibility() {
        if (!::headerView.isInitialized) return
        headerView.contentDescription = context.getString(
            if (expanded) R.string.section_expanded_desc else R.string.section_collapsed_desc,
            titleText,
        )
    }
}
