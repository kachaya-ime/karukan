package io.github.kachaya.karukan

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout

/**
 * Graffiti 手書き入力エリアのカスタム View。
 * 左側が英字 (ALPHA) エリア、右側が数字 (NUMERIC) エリア。
 * タッチ軌跡のリアルタイム描画とストローク終了時の認識処理を行います。
 */
@SuppressLint("ViewConstructor")
class GraffitiAreaView(
    context: Context,
    private val isDarkSupplier: () -> Boolean,
    private val onStrokeRecognized: (GraffitiStrokeRecognizer.RecognitionResult, Boolean) -> Unit
) : View(context) {

    private val currentPoints = mutableListOf<GraffitiStrokeRecognizer.Point>()
    private var isShiftMode: Boolean = false
    private var isCapsMode: Boolean = false
    private var isCtrlMode: Boolean = false

    private val strokePath = Path()
    private val recognitionPath = Path()

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 8f
    }

    private val startPointPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f
        pathEffect = DashPathEffect(floatArrayOf(12f, 12f), 0f)
    }

    private val guideTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 36f
        textAlign = Paint.Align.CENTER
    }

    private val modeIndicatorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 32f
        textAlign = Paint.Align.LEFT
    }

    init {
        isClickable = true
        isFocusable = true
    }

    fun resetMode() {
        GraffitiStrokeRecognizer.isPunctuationMode = false
        isShiftMode = false
        isCapsMode = false
        isCtrlMode = false
        invalidate()
    }

    fun setCtrlMode(enabled: Boolean) {
        if (isCtrlMode != enabled) {
            isCtrlMode = enabled
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val isDark = isDarkSupplier()
        val colors = ThemeColors.from(context, isDark)
        val width = width.toFloat()
        val height = height.toFloat()
        if (width <= 0 || height <= 0) return

        canvas.drawColor(colors.bg)

        val midX = width / 2f
        dividerPaint.color = colors.dividerColor
        canvas.drawLine(midX, 16f, midX, height - 16f, dividerPaint)

        guideTextPaint.color = colors.graffitiGuideText
        canvas.drawText("ABC", midX / 2f, height / 2f + 12f, guideTextPaint)
        canvas.drawText("123", midX + midX / 2f, height / 2f + 12f, guideTextPaint)

        modeIndicatorPaint.color = colors.graffitiIndicator
        var modeText = ""
        if (isCapsMode) {
            modeText += "[CAPS] "
        } else if (isShiftMode) {
            modeText += "[SHIFT] "
        }
        if (isCtrlMode) {
            modeText += "[CTRL] "
        }
        if (GraffitiStrokeRecognizer.isPunctuationMode) {
            modeText += "[PUNC •] "
        }
        if (modeText.isNotEmpty()) {
            canvas.drawText(modeText, 24f, 44f, modeIndicatorPaint)
        }

        if (currentPoints.isNotEmpty()) {
            strokePaint.color = colors.keyText
            canvas.drawPath(strokePath, strokePaint)

            startPointPaint.color = colors.keyText
            val first = currentPoints.first()
            canvas.drawCircle(first.x, first.y, 10f, startPointPaint)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val x = event.x
        val y = event.y

        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                currentPoints.clear()
                strokePath.reset()
                strokePath.moveTo(x, y)
                recognitionPath.reset()
                recognitionPath.moveTo(x, y)
                currentPoints.add(GraffitiStrokeRecognizer.Point(x, y))
                invalidate()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                currentPoints.add(GraffitiStrokeRecognizer.Point(x, y))
                strokePath.lineTo(x, y)
                recognitionPath.lineTo(x, y)
                invalidate()
                return true
            }

            MotionEvent.ACTION_UP -> {
                if (currentPoints.isNotEmpty()) {
                    currentPoints.add(GraffitiStrokeRecognizer.Point(x, y))
                    strokePath.lineTo(x, y)
                    recognitionPath.lineTo(x, y)
                    processStroke()
                }
                currentPoints.clear()
                strokePath.reset()
                recognitionPath.reset()
                invalidate()
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                currentPoints.clear()
                strokePath.reset()
                recognitionPath.reset()
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun processStroke() {
        val bounds = RectF(0f, 0f, width.toFloat(), height.toFloat())
        val result = GraffitiStrokeRecognizer.recognize(
            path = recognitionPath,
            bounds = bounds
        )
        when (result) {
            is GraffitiStrokeRecognizer.RecognitionResult.PunctuationShift -> {
                invalidate()
            }

            is GraffitiStrokeRecognizer.RecognitionResult.Shift -> {
                if (isCapsMode) {
                    isCapsMode = false
                    isShiftMode = false
                } else if (isShiftMode) {
                    isCapsMode = true
                    isShiftMode = false
                } else {
                    isShiftMode = true
                }
                invalidate()
            }

            is GraffitiStrokeRecognizer.RecognitionResult.Caps -> {
                isCapsMode = !isCapsMode
                isShiftMode = false
                invalidate()
            }

            is GraffitiStrokeRecognizer.RecognitionResult.CharResult -> {
                var char = result.char
                val isShiftActive = isCapsMode || isShiftMode
                if (isShiftActive) {
                    char = char.uppercase()
                    isShiftMode = false
                }
                invalidate()
                onStrokeRecognized(GraffitiStrokeRecognizer.RecognitionResult.CharResult(char), isShiftActive)
            }

            is GraffitiStrokeRecognizer.RecognitionResult.None -> {
            }

            else -> {
                onStrokeRecognized(result, false)
            }
        }
    }
}

/**
 * Palm OS Graffiti (unistroke) 手書き入力画面キーボードのプロバイダ兼レイアウト生成クラス。
 * 左右に補助キー列を縦配置し、中央に Graffiti 手書きエリア (GraffitiAreaView) を配置します。
 */
object GraffitiKeyboardLayout : KeyboardLayoutProvider {

    // ---------------------------------------------------------------------------------------------
    // Region: Container & Input State Management
    // ---------------------------------------------------------------------------------------------

    override val layoutId: String = "graffiti"
    override val rowCount: Int = 4

    private var activeSideButtons: List<KeyButton>? = null
    private var lastParamsRef: java.lang.ref.WeakReference<KeyboardCreateParams>? = null

    override fun createContainer(params: KeyboardCreateParams): LinearLayout {
        lastParamsRef = java.lang.ref.WeakReference(params)
        return createContainerInternal(params)
    }

    override fun updateInputMode(inputMode: InputMode) {
        val isDark = lastParamsRef?.get()?.isDarkSupplier?.invoke() ?: false
        activeSideButtons?.forEach { btn ->
            btn.updateInputMode(inputMode, isDark)
        }
    }

    override fun updateLanguageMode(isEnglishMode: Boolean) {
        val isDark = lastParamsRef?.get()?.isDarkSupplier?.invoke() ?: false
        activeSideButtons?.forEach { btn ->
            btn.updateLanguageMode(isEnglishMode, isDark)
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Region: Layout Construction & Key Handling
    // ---------------------------------------------------------------------------------------------

    private fun createContainerInternal(params: KeyboardCreateParams): LinearLayout {
        val context = params.context
        GraffitiStrokeRecognizer.loadTemplatesFromContext(context)

        val isDarkSupplier = params.isDarkSupplier
        val keyButtonHeightSupplier = params.keyButtonHeightSupplier
        val listener = params.listener

        var currentMode: QwertyMode = QwertyMode.NORMAL
        val sideButtons = mutableListOf<KeyButton>()
        var graffitiAreaView: GraffitiAreaView? = null

        fun updateMode(mode: QwertyMode) {
            currentMode = mode
            for (btn in sideButtons) {
                btn.updateMode(mode, isDarkSupplier())
            }
            graffitiAreaView?.setCtrlMode(mode == QwertyMode.CTRL)
        }

        fun handleStrokeResult(result: GraffitiStrokeRecognizer.RecognitionResult, isShift: Boolean) {
            if (result is GraffitiStrokeRecognizer.RecognitionResult.None) return
            listener.onKeyFeedback()
            val isCtrlMode = currentMode == QwertyMode.CTRL

            when (result) {
                is GraffitiStrokeRecognizer.RecognitionResult.CharResult -> {
                    if (isCtrlMode) {
                        listener.onCtrlShortcut(result.char)
                    } else {
                        listener.onKeyPress(result.char, isShift)
                    }
                }

                is GraffitiStrokeRecognizer.RecognitionResult.Space -> {
                    if (isCtrlMode) {
                        listener.onToggleLanguageMode()
                    } else {
                        listener.onSpaceOrConvert()
                    }
                }

                is GraffitiStrokeRecognizer.RecognitionResult.Backspace -> {
                    if (isCtrlMode) {
                        listener.onCtrlBackspace()
                    } else {
                        listener.onBackspace()
                    }
                }

                is GraffitiStrokeRecognizer.RecognitionResult.Return -> {
                    listener.onCommit()
                }

                is GraffitiStrokeRecognizer.RecognitionResult.DpadLeft -> {
                    listener.onDpadLeft()
                }

                is GraffitiStrokeRecognizer.RecognitionResult.DpadRight -> {
                    listener.onDpadRight()
                }

                is GraffitiStrokeRecognizer.RecognitionResult.DpadUp -> {
                    listener.onDpadUp()
                }

                is GraffitiStrokeRecognizer.RecognitionResult.DpadDown -> {
                    listener.onDpadDown()
                }

                is GraffitiStrokeRecognizer.RecognitionResult.Ctrl -> {
                    updateMode(if (isCtrlMode) QwertyMode.NORMAL else QwertyMode.CTRL)
                    return
                }

                is GraffitiStrokeRecognizer.RecognitionResult.Tab -> {
                    listener.onTab()
                }

                is GraffitiStrokeRecognizer.RecognitionResult.Cancel -> {
                    listener.onEsc()
                }

                else -> {}
            }

            if (isCtrlMode) {
                updateMode(QwertyMode.NORMAL)
            }
        }

        fun dispatchKeyAction(type: KeyType) {
            when (type) {
                KeyType.BACKSPACE -> listener.onBackspace()
                KeyType.DELETE -> listener.onDelete()
                KeyType.SPACE -> listener.onSpaceOrConvert()
                KeyType.ENTER -> listener.onCommit()
                KeyType.LANG -> listener.onToggleLanguageMode()
                KeyType.CHUNK_FIX -> listener.onFixChunk()
                KeyType.EMOJI -> listener.onToggleEmojiPalette()
                KeyType.DPAD_LEFT -> listener.onDpadLeft()
                KeyType.DPAD_RIGHT -> listener.onDpadRight()
                KeyType.DPAD_UP -> listener.onDpadUp()
                KeyType.DPAD_DOWN -> listener.onDpadDown()
                KeyType.TAB -> listener.onTab()
                KeyType.KATAKANA -> listener.onKatakana()
                KeyType.ESC -> listener.onEsc()
                else -> {}
            }
        }

        val rootLayout = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            isBaselineAligned = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val totalHeight = keyButtonHeightSupplier() * 4
        val sideKeyWidth = (56 * context.resources.displayMetrics.density).toInt()

        val leftKeySpecs = listOf(
            KeySpec("esc", KeyType.ESC),
            KeySpec("←", KeyType.DPAD_LEFT, repeatable = true),
            KeySpec("😊", KeyType.EMOJI, R.drawable.outline_emoji_emotions_24),
            KeySpec(
                normalText = "あa",
                shiftText = "あa",
                symbolText = "tab",
                normalType = KeyType.LANG,
                shiftType = KeyType.LANG,
                symbolType = KeyType.TAB
            )
        )
        val leftKeyHeight = totalHeight / leftKeySpecs.size

        val leftContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(sideKeyWidth, totalHeight)
        }
        for (spec in leftKeySpecs) {
            val btn = params.createKeyButton(spec, leftKeyHeight).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    0,
                    1f
                )
            }
            sideButtons.add(btn)
            leftContainer.addView(btn)
        }
        rootLayout.addView(leftContainer)

        graffitiAreaView = GraffitiAreaView(
            context = context,
            isDarkSupplier = isDarkSupplier,
            onStrokeRecognized = { result, isShift ->
                handleStrokeResult(result, isShift)
            }
        ).apply {
            layoutParams = LinearLayout.LayoutParams(
                0,
                totalHeight,
                1f
            )
        }
        rootLayout.addView(graffitiAreaView)

        val rightKeySpecs = listOf(
            KeySpec("⌫", normalType = KeyType.BACKSPACE, repeatable = true),
            KeySpec("→", KeyType.DPAD_RIGHT, repeatable = true),
            KeySpec("⌴", KeyType.SPACE),
            KeySpec("⏎", KeyType.ENTER)
        )
        val rightKeyHeight = totalHeight / rightKeySpecs.size

        val rightContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(sideKeyWidth, totalHeight)
        }
        for (spec in rightKeySpecs) {
            val btn = params.createKeyButton(spec, rightKeyHeight).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    0,
                    1f
                )
            }
            sideButtons.add(btn)
            rightContainer.addView(btn)
        }
        rootLayout.addView(rightContainer)

        for (btn in sideButtons) {
            btn.setOnClickListener {
                listener.onKeyFeedback()
                val isCtrlMode = currentMode == QwertyMode.CTRL
                if (isCtrlMode) {
                    when (btn.currentType) {
                        KeyType.CHARACTER -> {
                            listener.onCtrlShortcut(btn.spec.normalText)
                        }

                        KeyType.BACKSPACE -> {
                            listener.onCtrlBackspace()
                        }

                        KeyType.CTRL -> {
                            // Ctrl キー再タップで解除
                        }

                        else -> {
                            dispatchKeyAction(btn.currentType)
                        }
                    }
                    updateMode(QwertyMode.NORMAL)
                } else {
                    if (btn.currentType == KeyType.CTRL) {
                        updateMode(QwertyMode.CTRL)
                    } else {
                        dispatchKeyAction(btn.currentType)
                    }
                }
            }
        }

        activeSideButtons = sideButtons
        updateMode(currentMode)
        return rootLayout
    }
}
