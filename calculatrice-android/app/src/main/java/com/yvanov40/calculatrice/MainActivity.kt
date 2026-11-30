package com.yvanov40.calculatrice

import android.app.Activity
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import java.util.Locale

class MainActivity : Activity() {

    private lateinit var display: TextView
    private val expr = StringBuilder()
    private var justEvaluated = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        display = findViewById(R.id.display)

        val digits = mapOf(
            R.id.btn0 to "0", R.id.btn1 to "1", R.id.btn2 to "2", R.id.btn3 to "3",
            R.id.btn4 to "4", R.id.btn5 to "5", R.id.btn6 to "6", R.id.btn7 to "7",
            R.id.btn8 to "8", R.id.btn9 to "9"
        )
        digits.forEach { (id, d) -> findViewById<Button>(id).setOnClickListener { onDigit(d) } }

        findViewById<Button>(R.id.btnDot).setOnClickListener { onDot() }
        findViewById<Button>(R.id.btnAdd).setOnClickListener { onOperator("+") }
        findViewById<Button>(R.id.btnSub).setOnClickListener { onOperator("-") }
        findViewById<Button>(R.id.btnMul).setOnClickListener { onOperator("×") }
        findViewById<Button>(R.id.btnDiv).setOnClickListener { onOperator("÷") }
        findViewById<Button>(R.id.btnPercent).setOnClickListener { onPercent() }
        findViewById<Button>(R.id.btnEquals).setOnClickListener { onEquals() }
        findViewById<Button>(R.id.btnClear).setOnClickListener { onClear() }
        findViewById<Button>(R.id.btnDelete).setOnClickListener { onDelete() }

        refresh()
    }

    private fun onDigit(d: String) {
        if (justEvaluated) {
            expr.clear()
            justEvaluated = false
        }
        val last = expr.lastOrNull()
        if (last == '%') return
        if (currentNumber().length >= 12) return
        if (expr.length >= 30) return
        if (currentNumber() == "0") expr.setLength(expr.length - 1)
        expr.append(d)
        refresh()
    }

    private fun onDot() {
        if (justEvaluated) {
            expr.clear()
            justEvaluated = false
        }
        if (expr.lastOrNull() == '%') return
        if (currentNumber().contains('.')) return
        if (currentNumber().isEmpty()) expr.append('0')
        expr.append('.')
        refresh()
    }

    private fun onOperator(op: String) {
        justEvaluated = false
        if (display.text.toString() == "Erreur") expr.clear()
        when (expr.lastOrNull()) {
            null -> if (op == "-") expr.append(op)
            '+' , '-', '×', '÷' -> {
                expr.setLength(expr.length - 1)
                expr.append(op)
            }
            else -> expr.append(op)
        }
        refresh()
    }

    private fun onPercent() {
        if (justEvaluated) justEvaluated = false
        if (expr.lastOrNull()?.isDigit() == true) expr.append('%')
        refresh()
    }

    private fun onEquals() {
        val result = evaluate(expr.toString()) ?: return
        val formatted = formatResult(result)
        display.text = formatted
        expr.setLength(0)
        expr.append(formatted.replace(',', '.'))
        justEvaluated = true
    }

    private fun onClear() {
        expr.clear()
        justEvaluated = false
        refresh()
    }

    private fun onDelete() {
        if (justEvaluated) {
            justEvaluated = false
        }
        if (expr.isNotEmpty()) expr.setLength(expr.length - 1)
        refresh()
    }

    private fun refresh() {
        display.text = if (expr.isEmpty()) "0" else expr.toString().replace('.', ',')
    }

    private fun currentNumber(): String {
        val s = expr.toString()
        val start = s.indexOfLast { !it.isDigit() && it != '.' && it != '%' } + 1
        return s.substring(start)
    }

    private fun evaluate(raw: String): Double? {
        val tokens = tokenize(raw) ?: return null
        if (tokens.isEmpty()) return null
        if (tokens.last() in setOf("+", "-", "×", "÷") || tokens.last() == "%") return null
        if (tokens.size == 1) return tokens[0].toDoubleOrNull()
        return evalRpn(toRpn(tokens) ?: return null)
    }

    private fun tokenize(s: String): List<String>? {
        val tokens = mutableListOf<String>()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c.isDigit() || c == '.' -> {
                    var j = i
                    while (j < s.length && (s[j].isDigit() || s[j] == '.')) j++
                    tokens.add(s.substring(i, j))
                    i = j
                }
                c == '-' && (tokens.isEmpty() || tokens.last() in setOf("+", "-", "×", "÷")) -> {
                    var j = i + 1
                    while (j < s.length && (s[j].isDigit() || s[j] == '.')) j++
                    if (j == i + 1) return null
                    tokens.add(s.substring(i, j))
                    i = j
                }
                c == '%' -> {
                    val last = tokens.removeLastOrNull() ?: return null
                    val v = last.toDoubleOrNull() ?: return null
                    tokens.add((v / 100.0).toString())
                    i++
                }
                c == '+' || c == '×' || c == '÷' -> {
                    tokens.add(c.toString())
                    i++
                }
                else -> return null
            }
        }
        return tokens
    }

    private fun toRpn(tokens: List<String>): List<String>? {
        val out = mutableListOf<String>()
        val ops = ArrayDeque<Char>()
        fun prec(c: Char) = if (c == '+' || c == '-') 1 else 2
        for (t in tokens) {
            val v = t.toDoubleOrNull()
            if (v != null) {
                out.add(t)
            } else if (t.length == 1 && t[0] in "+-×÷") {
                while (ops.isNotEmpty() && prec(ops.last()) >= prec(t[0])) out.add(ops.removeLast().toString())
                ops.addLast(t[0])
            } else {
                return null
            }
        }
        while (ops.isNotEmpty()) out.add(ops.removeLast().toString())
        return out
    }

    private fun evalRpn(rpn: List<String>): Double? {
        val stack = ArrayDeque<Double>()
        for (t in rpn) {
            val v = t.toDoubleOrNull()
            if (v != null) {
                stack.addLast(v)
            } else {
                val b = stack.removeLastOrNull() ?: return null
                val a = stack.removeLastOrNull() ?: return null
                val r = when (t[0]) {
                    '+' -> a + b
                    '-' -> a - b
                    '×' -> a * b
                    '÷' -> if (b == 0.0) return null else a / b
                    else -> return null
                }
                stack.addLast(r)
            }
        }
        return stack.lastOrNull()
    }

    private fun formatResult(d: Double): String {
        if (d.isNaN() || d.isInfinite()) return "Erreur"
        val s = if (d == Math.floor(d) && Math.abs(d) < 1e12) {
            d.toLong().toString()
        } else {
            var str = String.format(Locale.US, "%.10f", d).trimEnd('0').trimEnd('.')
            if (str.replace("-", "").replace(".", "").length > 12) {
                str = String.format(Locale.US, "%.9G", d)
            }
            str
        }
        return s.replace('.', ',')
    }
}
