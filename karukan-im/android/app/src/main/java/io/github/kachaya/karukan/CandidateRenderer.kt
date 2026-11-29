package io.github.kachaya.karukan

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 入力ビュー内の候補一覧（水平バー・展開フローレイアウト）と
 * フローティング候補一覧（フローレイアウト）で候補ビューの生成・描画・スタイリングを共通化する最適化済みレンダラークラスです。
 */
object CandidateRenderer {

    private const val MAX_RENDER_CANDIDATES = 100

    private data class DrawableCacheKey(
        val bgColor: Int,
        val strokeColor: Int,
        val cornerRadius: Float,
        val strokeWidth: Int
    )

    private val drawableCache = HashMap<DrawableCacheKey, GradientDrawable>()

    private fun createDrawable(
        bgColor: Int,
        strokeColor: Int,
        cornerRadius: Float,
        strokeWidth: Int
    ): GradientDrawable {
        val key = DrawableCacheKey(bgColor, strokeColor, cornerRadius, strokeWidth)
        val template = drawableCache.getOrPut(key) {
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(bgColor)
                this.cornerRadius = cornerRadius
                setStroke(strokeWidth, strokeColor)
            }
        }
        return (template.constantState?.newDrawable()?.mutate() as? GradientDrawable)
            ?: GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(bgColor)
                this.cornerRadius = cornerRadius
                setStroke(strokeWidth, strokeColor)
            }
    }

    private class ChildState(
        var isSelected: Boolean,
        var text: CharSequence,
        var bgColor: Int = 0
    )

    fun render(
        container: ViewGroup,
        candidates: List<String>,
        selectedIndex: Int,
        colors: ThemeColors,
        showAnnotations: Boolean,
        isSingleRowBar: Boolean,
        dpToPx: (Float) -> Int,
        onItemClick: (index: Int, rawCandidate: String) -> Unit
    ) {
        val targetCount = minOf(candidates.size, MAX_RENDER_CANDIDATES)
        val existingCount = container.childCount

        if (existingCount > targetCount) {
            container.removeViews(targetCount, existingCount - targetCount)
        }

        val context = container.context
        val paddingH = dpToPx(6f)
        val paddingV = dpToPx(6f)
        val density = context.resources.displayMetrics.density
        val cornerRadius = 6 * density
        val strokeWidth = dpToPx(1f)
        val strokeColor = colors.strokeBorderColor

        for (i in 0 until targetCount) {
            val rawCandidate = candidates[i]
            val isSelected = (i == selectedIndex)

            val displayCandidate = if (showAnnotations) {
                TextTransformUtils.formatCandidateText(rawCandidate)
            } else {
                rawCandidate.extractPureCandidate()
            }

            val child: TextView
            val state: ChildState

            if (i < container.childCount) {
                child = container.getChildAt(i) as TextView
                val existingState = child.tag as? ChildState
                if (existingState != null) {
                    state = existingState
                } else {
                    state = ChildState(!isSelected, "", 0)
                    child.tag = state
                }
            } else {
                child = TextView(context).apply {
                    textSize = 16f
                    gravity = Gravity.CENTER
                    setPadding(paddingH, paddingV, paddingH, paddingV)
                    isClickable = true
                    isFocusable = false
                }
                state = ChildState(!isSelected, "", 0)
                child.tag = state

                val lp = if (isSingleRowBar) {
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        if (i > 0) setMargins(dpToPx(6f), 0, 0, 0) else setMargins(0, 0, 0, 0)
                    }
                } else {
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                }
                child.layoutParams = lp
                container.addView(child)
            }

            if (state.text != displayCandidate) {
                child.text = displayCandidate
                state.text = displayCandidate
            }

            val currentBgColor = if (isSelected) colors.candidateSelectedBg else colors.candidateBg
            if (state.isSelected != isSelected || state.bgColor != currentBgColor || child.background == null) {
                child.background = createDrawable(currentBgColor, strokeColor, cornerRadius, strokeWidth)
                if (isSelected) {
                    child.setTextColor(colors.candidateSelectedText)
                } else {
                    child.setTextColor(colors.candidateText)
                }
                state.isSelected = isSelected
                state.bgColor = currentBgColor
            }

            child.setOnClickListener {
                onItemClick(i, rawCandidate)
            }
        }
    }
}
