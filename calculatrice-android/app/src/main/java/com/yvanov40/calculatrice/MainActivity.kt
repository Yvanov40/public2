package com.yvanov40.calculatrice

import android.app.Activity
import android.content.Context
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.ListView
import android.widget.TextView
import java.util.Locale

class MainActivity : Activity() {

    private lateinit var tvExpr: TextView
    private lateinit var tvResult: TextView
    private lateinit var tvAngle: TextView
    private lateinit var sciRows: View
    private lateinit var historyPanel: View
    private lateinit var lvHistory: ListView

    private val expr = StringBuilder()
    private var justEvaluated = false
    private var degrees = true
    private var fxVisible = false

    private val history = mutableListOf<Pair<String, String>>()
    private lateinit var historyAdapter: ArrayAdapter<String>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvExpr = findViewById(R.id.tvExpr)
        tvResult = findViewById(R.id.tvResult)
        tvAngle = findViewById(R.id.btnAngle)
        sciRows = findViewById(R.id.sciRows)
        historyPanel = findViewById(R.id.historyPanel)
        lvHistory = findViewById(R.id.lvHistory)

        loadHistory()
        historyAdapter = ArrayAdapter(this, android.R.layout.simple_list_item_1)
        lvHistory.adapter = historyAdapter
        lvHistory.setOnItemClickListener { _, _, pos, _ ->
            vibrate(lvHistory)
            expr.setLength(0)
            expr.append(history[pos].second)
            justEvaluated = false
            refresh()
            toggleHistory(false)
        }

        findViewById<TextView>(R.id.btnFx).setOnClickListener { v ->
            vibrate(v)
            fxVisible = !fxVisible
            sciRows.visibility = if (fxVisible) View.VISIBLE else View.GONE
        }
        tvAngle.setOnClickListener { v ->
            vibrate(v)
            degrees = !degrees
            tvAngle.text = if (degrees) getString(R.string.deg) else "RAD"
        }
        findViewById<TextView>(R.id.btnHist).setOnClickListener { v ->
            vibrate(v)
            toggleHistory(historyPanel.visibility != View.VISIBLE)
        }
        findViewById<Button>(R.id.btnClearHist).setOnClickListener { v ->
            vibrate(v)
            history.clear()
            saveHistory()
            refreshHistory()
        }

        val digits = mapOf(
            R.id.btn0 to "0", R.id.btn1 to "1", R.id.btn2 to "2", R.id.btn3 to "3",
            R.id.btn4 to "4", R.id.btn5 to "5", R.id.btn6 to "6", R.id.btn7 to "7",
            R.id.btn8 to "8", R.id.btn9 to "9"
        )
        digits.forEach { (id, d) ->
            findViewById<Button>(id).setOnClickListener { v -> vibrate(v); pressDigit(d) }
        }

        findViewById<Button>(R.id.btnDot).setOnClickListener { v -> vibrate(v); pressDot() }
        findViewById<Button>(R.id.btnAdd).setOnClickListener { v -> vibrate(v); pressOp('+') }
        findViewById<Button>(R.id.btnSub).setOnClickListener { v -> vibrate(v); pressOp('-') }
        findViewById<Button>(R.id.btnMul).setOnClickListener { v -> vibrate(v); pressOp('×') }
        findViewById<Button>(R.id.btnDiv).setOnClickListener { v -> vibrate(v); pressOp('÷') }
        findViewById<Button>(R.id.btnPow).setOnClickListener { v -> vibrate(v); pressOp('^') }
        findViewById<Button>(R.id.btnPercent).setOnClickListener { v -> vibrate(v); pressPercent() }
        findViewById<Button>(R.id.btnEquals).setOnClickListener { v -> vibrate(v); pressEquals() }
        findViewById<Button>(R.id.btnClear).setOnClickListener { v -> vibrate(v); pressClear() }
        findViewById<Button>(R.id.btnDelete).setOnClickListener { v -> vibrate(v); pressDelete() }
        findViewById<Button>(R.id.btnDelete).setOnLongClickListener { v ->
            vibrate(v)
            pressClear()
            true
        }

        val funcs = mapOf(
            R.id.btnSin to "sin", R.id.btnCos to "cos", R.id.btnTan to "tan",
            R.id.btnLn to "ln", R.id.btnLog to "log", R.id.btnSqrt to "√"
        )
        funcs.forEach { (id, f) ->
            findViewById<Button>(id).setOnClickListener { v -> vibrate(v); pressFunc(f) }
        }

        findViewById<Button>(R.id.btnPi).setOnClickListener { v -> vibrate(v); pressPi() }
        findViewById<Button>(R.id.btnOpen).setOnClickListener { v -> vibrate(v); pressOpen() }
        findViewById<Button>(R.id.btnClose).setOnClickListener { v -> vibrate(v); pressClose() }

        refresh()
    }

    private fun vibrate(v: View) {
        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
    }

    private fun startNewIfDone() {
        if (justEvaluated) {
            expr.setLength(0)
            justEvaluated = false
        }
    }

    private fun pressDigit(d: String) {
        startNewIfDone()
        if (expr.length >= 60) return
        when (expr.lastOrNull()) {
            null -> expr.append(d)
            '%' -> return
            ')', 'π' -> { expr.append('×'); expr.append(d) }
            else -> {
                if (currentNumber().length >= 12) return
                if (currentNumber() == "0") expr.setLength(expr.length - 1)
                expr.append(d)
            }
        }
        refresh()
    }

    private fun pressDot() {
        startNewIfDone()
        if (expr.length >= 60) return
        when (expr.lastOrNull()) {
            '%' -> return
            ')', 'π' -> expr.append("×0.")
            else -> {
                if (currentNumber().contains('.')) return
                if (currentNumber().isEmpty()) expr.append('0')
                expr.append('.')
            }
        }
        refresh()
    }

    private fun pressOp(op: Char) {
        justEvaluated = false
        when (expr.lastOrNull()) {
            null, '(' -> if (op == '-') expr.append(op)
            '+', '-', '×', '÷', '^' -> {
                expr.setLength(expr.length - 1)
                expr.append(op)
            }
            else -> expr.append(op)
        }
        refresh()
    }

    private fun pressFunc(name: String) {
        startNewIfDone()
        if (expr.length >= 55) return
        when (expr.lastOrNull()) {
            null, '(', '+', '-', '×', '÷', '^' -> {}
            else -> expr.append('×')
        }
        expr.append(name).append('(')
        refresh()
    }

    private fun pressPi() {
        startNewIfDone()
        if (expr.length >= 60) return
        when (expr.lastOrNull()) {
            null, '(', '+', '-', '×', '÷', '^' -> {}
            else -> expr.append('×')
        }
        expr.append('π')
        refresh()
    }

    private fun pressOpen() {
        startNewIfDone()
        if (expr.length >= 60) return
        when (expr.lastOrNull()) {
            null, '(', '+', '-', '×', '÷', '^' -> {}
            else -> expr.append('×')
        }
        expr.append('(')
        refresh()
    }

    private fun pressClose() {
        justEvaluated = false
        val last = expr.lastOrNull()
        if (expr.count { it == '(' } > expr.count { it == ')' } &&
            (last?.isDigit() == true || last == ')' || last == '%' || last == 'π')
        ) expr.append(')')
        refresh()
    }

    private fun pressPercent() {
        justEvaluated = false
        val last = expr.lastOrNull()
        if (last?.isDigit() == true || last == ')') expr.append('%')
        refresh()
    }

    private fun pressEquals() {
        if (justEvaluated) return
        val s = expr.toString()
        if (s.isEmpty()) return
        val v = evaluate(s) ?: return
        val formatted = formatResult(v)
        val shownExpr = s.replace('.', ',')
        expr.setLength(0)
        expr.append(toInternalString(v))
        justEvaluated = true
        tvExpr.text = "$shownExpr ="
        tvResult.text = formatted
        addHistory("$shownExpr = $formatted", toInternalString(v))
    }

    private fun pressClear() {
        expr.setLength(0)
        justEvaluated = false
        refresh()
    }

    private fun pressDelete() {
        justEvaluated = false
        if (expr.isNotEmpty()) {
            val m = Regex("(sin|cos|tan|log|ln|√)\\($").find(expr.toString())
            if (m != null) expr.setLength(expr.length - m.value.length)
            else expr.setLength(expr.length - 1)
        }
        refresh()
    }

    private fun refresh() {
        val s = expr.toString()
        tvExpr.text = s.replace('.', ',')
        tvResult.text = when {
            s.isEmpty() -> ""
            justEvaluated || !isPlainNumber(s) -> livePreview() ?: ""
            else -> ""
        }
    }

    private fun livePreview(): String? {
        if (expr.isEmpty()) return null
        val v = evaluate(expr.toString()) ?: return null
        return formatResult(v)
    }

    private fun isPlainNumber(s: String): Boolean =
        s.matches(Regex("-?\\d+(\\.\\d+)?"))

    private fun currentNumber(): String {
        val s = expr.toString()
        val start = s.indexOfLast {
            it == '(' || it == ')' || it == '+' || it == '-' || it == '×' ||
                it == '÷' || it == '^' || it == '%' || it == 'π' || it == '√' || it.isLetter()
        } + 1
        return s.substring(start)
    }

    private fun evaluate(s: String): Double? = try {
        val v = Parser(s, degrees).parse()
        if (v.isNaN() || v.isInfinite()) null else v
    } catch (e: Exception) {
        null
    }

    private fun formatResult(d: Double): String {
        if (d.isNaN() || d.isInfinite()) return "Erreur"
        var v = d
        if (Math.abs(v) < 1e7) v = Math.round(v * 1e10) / 1e10
        val s = if (v == Math.floor(v) && Math.abs(v) < 1e12) {
            v.toLong().toString()
        } else {
            var str = String.format(Locale.US, "%.10f", v).trimEnd('0').trimEnd('.')
            if (str.length > 13) str = String.format(Locale.US, "%.9G", v)
            str
        }
        return s.replace('.', ',')
    }

    private fun toInternalString(v: Double): String {
        if (v.isNaN() || v.isInfinite()) return "0"
        val abs = Math.abs(v)
        val s = if (abs < 1e15) {
            String.format(Locale.US, "%.10f", v).trimEnd('0').trimEnd('.')
        } else {
            String.format(Locale.US, "%.0f", v)
        }
        return if (s == "-0") "0" else s
    }

    private fun toggleHistory(show: Boolean) {
        historyPanel.visibility = if (show) View.VISIBLE else View.GONE
        if (show) refreshHistory()
    }

    private fun refreshHistory() {
        historyAdapter.clear()
        historyAdapter.addAll(history.map { it.first })
        historyAdapter.notifyDataSetChanged()
    }

    private fun addHistory(display: String, resultInternal: String) {
        history.add(0, display to resultInternal)
        if (history.size > 30) history.removeAt(history.size - 1)
        saveHistory()
        refreshHistory()
    }

    private fun saveHistory() {
        getSharedPreferences("calc", Context.MODE_PRIVATE).edit()
            .putString("hist", history.joinToString("\n") { "${it.first}\u0001${it.second}" })
            .apply()
    }

    private fun loadHistory() {
        val raw = getSharedPreferences("calc", Context.MODE_PRIVATE).getString("hist", "") ?: ""
        raw.split('\n').filter { it.contains('\u0001') }.take(30).forEach {
            val parts = it.split('\u0001', limit = 2)
            history.add(parts[0] to parts[1])
        }
    }

    private class Parser(private val s: String, private val degrees: Boolean) {
        private var i = 0

        fun parse(): Double {
            val v = expression()
            if (i < s.length) throw IllegalArgumentException("inattendu: ${s[i]}")
            return v
        }

        private fun expression(): Double {
            var v = term()
            while (i < s.length && (s[i] == '+' || s[i] == '-')) {
                val op = s[i++]
                val r = term()
                v = if (op == '+') v + r else v - r
            }
            return v
        }

        private fun term(): Double {
            var v = unary()
            while (i < s.length && (s[i] == '×' || s[i] == '÷')) {
                val op = s[i++]
                val r = unary()
                v = if (op == '×') v * r else {
                    if (r == 0.0) throw ArithmeticException("division par zéro")
                    v / r
                }
            }
            return v
        }

        private fun unary(): Double =
            if (i < s.length && s[i] == '-') {
                i++
                -unary()
            } else {
                power()
            }

        private fun power(): Double {
            val base = postfix()
            if (i < s.length && s[i] == '^') {
                i++
                return Math.pow(base, unary())
            }
            return base
        }

        private fun postfix(): Double {
            var v = atom()
            while (i < s.length && s[i] == '%') {
                i++
                v /= 100.0
            }
            return v
        }

        private fun atom(): Double {
            if (i >= s.length) throw IllegalArgumentException("fin inattendue")
            val c = s[i]
            return when {
                c.isDigit() || c == '.' -> number()
                c == 'π' -> { i++; Math.PI }
                c == '√' -> { i++; applyFunc("√", argument()) }
                c == '(' -> parenthesized()
                c.isLetter() -> {
                    val start = i
                    while (i < s.length && s[i].isLetter()) i++
                    when (val name = s.substring(start, i)) {
                        "sin", "cos", "tan", "ln", "log" -> applyFunc(name, argument())
                        else -> throw IllegalArgumentException(name)
                    }
                }
                else -> throw IllegalArgumentException("inattendu: $c")
            }
        }

        private fun parenthesized(): Double {
            i++
            val v = expression()
            if (i >= s.length || s[i] != ')') throw IllegalArgumentException(") attendue")
            i++
            return v
        }

        private fun argument(): Double =
            if (i < s.length && s[i] == '(') parenthesized() else postfix()

        private fun number(): Double {
            val start = i
            var dots = 0
            while (i < s.length && (s[i].isDigit() || s[i] == '.')) {
                if (s[i] == '.') dots++
                i++
            }
            if (dots > 1) throw IllegalArgumentException("nombre invalide")
            val t = s.substring(start, i)
            return t.toDoubleOrNull() ?: throw IllegalArgumentException("nombre invalide: $t")
        }

        private fun applyFunc(name: String, x: Double): Double = when (name) {
            "sin" -> Math.sin(if (degrees) Math.toRadians(x) else x)
            "cos" -> Math.cos(if (degrees) Math.toRadians(x) else x)
            "tan" -> Math.tan(if (degrees) Math.toRadians(x) else x)
            "ln" -> if (x <= 0) throw ArithmeticException("ln") else Math.log(x)
            "log" -> if (x <= 0) throw ArithmeticException("log") else Math.log10(x)
            "√" -> if (x < 0) throw ArithmeticException("√") else Math.sqrt(x)
            else -> throw IllegalArgumentException(name)
        }
    }
}
