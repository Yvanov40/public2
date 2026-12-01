package com.yvanov40.calculatrice

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale

class MainActivity : Activity() {

    private lateinit var sheet: LinearLayout
    private lateinit var tvAngle: TextView
    private var degrees = true
    private var lastFocused: EditText? = null

    private abstract class Row {
        abstract val view: LinearLayout
    }

    private class LineRow(
        override val view: LinearLayout,
        val input: EditText,
        val result: TextView
    ) : Row()

    private class CellView(
        val input: EditText,
        val value: TextView,
        val ref: String
    )

    private class TableBlock(
        override val view: LinearLayout,
        val body: LinearLayout,
        val cells: MutableList<CellView>,
        var dataRows: Int
    ) : Row()

    private val rows = mutableListOf<Row>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        sheet = findViewById(R.id.sheet)
        tvAngle = findViewById(R.id.btnAngle)

        tvAngle.setOnClickListener { v ->
            vibrate(v)
            degrees = !degrees
            tvAngle.text = if (degrees) getString(R.string.deg) else "RAD"
        }
        findViewById<TextView>(R.id.btnUpdate).setOnClickListener { v ->
            vibrate(v)
            Updater(this).checkAndInstall()
        }
        findViewById<TextView>(R.id.btnHelp).setOnClickListener { v ->
            vibrate(v)
            AlertDialog.Builder(this)
                .setTitle(R.string.help)
                .setMessage(R.string.help_message)
                .setPositiveButton("OK", null)
                .show()
        }
        findViewById<TextView>(R.id.btnAddLine).setOnClickListener { v ->
            vibrate(v)
            addLine()
        }
        findViewById<TextView>(R.id.btnAddTable).setOnClickListener { v ->
            vibrate(v)
            addTable()
        }
        findViewById<TextView>(R.id.btnClearSheet).setOnClickListener { v ->
            vibrate(v)
            clearSheet()
        }

        buildChipBar()
        loadSheet()
        if (rows.isEmpty()) addLine()
        refresh()
    }

    override fun onPause() {
        super.onPause()
        saveSheet()
    }

    private fun vibrate(v: View) {
        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
    }

    private fun dp(v: Int): Int = Math.round(v * resources.displayMetrics.density)

    private fun watcher(): TextWatcher = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun afterTextChanged(s: Editable?) = refresh()
    }

    private fun buildChipBar() {
        val bar = findViewById<LinearLayout>(R.id.chipBar)
        val chips = listOf(
            "SOMME(", "MOYENNE(", "MIN(", "MAX(", "NB(", "ABS(",
            "√(", "π", "^", "%", "(", ")", ":", ";"
        )
        chips.forEach { c ->
            val t = TextView(this).apply {
                text = c
                textSize = 14f
                setTextColor(getColor(R.color.key_soft_text))
                setBackgroundResource(R.drawable.bg_key_soft)
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(7), dp(12), dp(7))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(6) }
                setOnClickListener { v -> vibrate(v); insert(c) }
            }
            bar.addView(t)
        }
    }

    private fun insert(text: String) {
        var target = lastFocused
        if (target == null || target.parent == null) {
            target = (rows.lastOrNull { it is LineRow } as? LineRow)?.input
            if (target == null) {
                addLine()
                target = (rows.last() as LineRow).input
            }
        }
        val edit = target!!
        val start = Math.max(0, edit.selectionStart)
        val end = Math.max(start, edit.selectionEnd)
        edit.text.replace(start, end, text)
        edit.setSelection(start + text.length)
        edit.requestFocus()
    }

    private fun makeInput(textSize: Float, padH: Int, padV: Int): EditText =
        EditText(this).apply {
            setTextSize(textSize)
            setSingleLine(true)
            setTextColor(getColor(R.color.text))
            setHintTextColor(getColor(R.color.preview))
            setBackgroundResource(R.drawable.bg_cell)
            setPadding(dp(padH), dp(padV), dp(padH), dp(padV))
            includeFontPadding = false
            setOnFocusChangeListener { _, hasFocus -> if (hasFocus) lastFocused = this }
        }

    private fun addLine(initial: String = "") {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(5), 0, dp(5))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val input = makeInput(16f, 12, 10).apply {
            hint = "12+5×3   ou   tva = 20%"
            setText(initial)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            addTextChangedListener(watcher())
        }
        val result = TextView(this).apply {
            textSize = 18f
            setTextColor(getColor(R.color.accent))
            setMinWidth(dp(72))
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(8) }
        }
        val del = TextView(this).apply {
            text = "✕"
            textSize = 16f
            setTextColor(getColor(R.color.preview))
            setPadding(dp(12), dp(8), dp(4), dp(8))
            setOnClickListener { v -> vibrate(v); removeRow(row) }
        }
        row.addView(input)
        row.addView(result)
        row.addView(del)
        sheet.addView(row)
        rows.add(LineRow(row, input, result))
        refresh()
    }

    private fun addTable(dataRows: Int = 4, savedCells: List<String>? = null) {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_table)
            setPadding(dp(10), dp(8), dp(10), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6); bottomMargin = dp(6) }
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(TextView(this).apply {
            text = getString(R.string.table_title)
            textSize = 13f
            setTextColor(getColor(R.color.preview))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        header.addView(TextView(this).apply {
            text = "✕"
            textSize = 16f
            setTextColor(getColor(R.color.preview))
            setPadding(dp(12), dp(6), dp(4), dp(6))
            setOnClickListener { v -> vibrate(v); removeRow(container) }
        })
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        container.addView(header)
        container.addView(body)
        val block = TableBlock(container, body, mutableListOf(), 0)
        rows.add(block)
        repeat(dataRows) { addTableRow(block) }
        if (savedCells != null) {
            savedCells.forEachIndexed { idx, txt ->
                if (idx < block.cells.size) block.cells[idx].input.setText(txt)
            }
        }
        container.addView(TextView(this).apply {
            text = getString(R.string.add_table_row)
            textSize = 13f
            setTextColor(getColor(R.color.accent))
            setPadding(0, dp(8), 0, 0)
            setOnClickListener { v -> vibrate(v); addTableRow(block); refresh() }
        })
        sheet.addView(container)
        refresh()
    }

    private fun addTableRow(t: TableBlock) {
        t.dataRows++
        val rowIndex = t.dataRows
        val line = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(4), 0, 0)
        }
        for (col in 0 until 3) {
            val ref = "${'A' + col}$rowIndex"
            val colBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { marginEnd = dp(6) }
            }
            val input = makeInput(14f, 8, 8).apply {
                hint = ref
                addTextChangedListener(watcher())
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            val value = TextView(this).apply {
                textSize = 11f
                setTextColor(getColor(R.color.preview))
                setPadding(dp(8), dp(2), dp(8), 0)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            colBox.addView(input)
            colBox.addView(value)
            line.addView(colBox)
            t.cells.add(CellView(input, value, ref.lowercase(Locale.US)))
        }
        t.body.addView(line)
    }

    private fun removeRow(rowView: LinearLayout) {
        val idx = rows.indexOfFirst { it.view == rowView }
        if (idx >= 0) {
            sheet.removeView(rowView)
            rows.removeAt(idx)
            refresh()
        }
    }

    private fun clearSheet() {
        sheet.removeAllViews()
        rows.clear()
        addLine()
        refresh()
    }

    private fun refresh() {
        val vars = HashMap<String, Double>()
        val resolvers = HashMap<TableBlock, TableResolver>()
        var lastTable: TableBlock? = null
        for (row in rows) {
            when (row) {
                is TableBlock -> {
                    lastTable = row
                    val resolver = TableResolver(row, vars)
                    resolvers[row] = resolver
                    for (cell in row.cells) {
                        val text = cell.input.text.toString().trim()
                        if (text.isEmpty()) {
                            cell.value.text = ""
                            continue
                        }
                        val v = try {
                            resolver.resolve(cell.ref)
                        } catch (e: Exception) {
                            null
                        }
                        cell.value.text = if (v != null) formatResult(v) else "?"
                    }
                }
                is LineRow -> {
                    val text = row.input.text.toString().trim()
                    if (text.isEmpty()) {
                        row.result.text = ""
                        continue
                    }
                    val toEval = if (text.startsWith("=")) text.substring(1) else text
                    val assign = Regex("^([a-zA-Z][a-zA-Z0-9]{0,7})\\s*=\\s*(.+)$").find(toEval)
                    val resolverFn = lastTable?.let { t ->
                        val r = resolvers[t]
                        { ref: String -> r!!.resolve(ref) }
                    }
                    if (assign != null && isValidVarName(assign.groupValues[1])) {
                        val v = evaluate(assign.groupValues[2], vars, resolverFn)
                        if (v != null) {
                            vars[assign.groupValues[1].lowercase(Locale.US)] = v
                            row.result.text = formatResult(v)
                        } else {
                            row.result.text = "?"
                        }
                    } else {
                        val v = evaluate(toEval, vars, resolverFn)
                        row.result.text = if (v != null) formatResult(v) else "?"
                    }
                }
            }
        }
    }

    private fun isValidVarName(name: String): Boolean {
        if (!name.matches(Regex("[a-zA-Z][a-zA-Z0-9]{0,7}"))) return false
        if (name.matches(Regex("[a-hA-H]\\d+"))) return false
        return name.lowercase(Locale.US) !in setOf(
            "somme", "moyenne", "min", "max", "nb", "abs",
            "sin", "cos", "tan", "ln", "log", "sqrt", "pi"
        )
    }

    private fun evaluate(formula: String, vars: Map<String, Double>, cells: ((String) -> Double)?): Double? {
        val f = formula.trim().replace(',', '.').replace(" ", "")
        if (f.isEmpty()) return null
        return try {
            val v = Parser(f, vars, cells ?: { _ -> 0.0 }, degrees).parse()
            if (v.isNaN() || v.isInfinite()) null else v
        } catch (e: Exception) {
            null
        }
    }

    private inner class TableResolver(private val t: TableBlock, private val vars: Map<String, Double>) {
        private val computed = HashMap<String, Double>()
        private val resolving = HashSet<String>()

        fun resolve(refRaw: String): Double {
            val ref = refRaw.lowercase(Locale.US)
            computed[ref]?.let { return it }
            val cell = t.cells.firstOrNull { it.ref == ref } ?: return 0.0
            val text = cell.input.text.toString().trim()
            if (text.isEmpty()) return 0.0
            if (!resolving.add(ref)) throw ArithmeticException("référence circulaire")
            try {
                val v = evaluate(text, vars) { r -> resolve(r) }
                    ?: throw ArithmeticException("formule invalide")
                computed[ref] = v
                return v
            } finally {
                resolving.remove(ref)
            }
        }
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

    private fun saveSheet() {
        val sb = StringBuilder()
        for (row in rows) {
            when (row) {
                is LineRow -> sb.append("L\t").append(row.input.text.toString()).append('\n')
                is TableBlock -> {
                    sb.append("T\t").append(row.dataRows)
                    for (c in row.cells) sb.append('\t').append(c.input.text.toString())
                    sb.append('\n')
                }
            }
        }
        getSharedPreferences("calc", Context.MODE_PRIVATE)
            .edit().putString("sheet", sb.toString()).apply()
    }

    private fun loadSheet() {
        val raw = getSharedPreferences("calc", Context.MODE_PRIVATE).getString("sheet", "") ?: ""
        for (line in raw.split('\n')) {
            if (line.isEmpty()) continue
            val parts = line.split('\t')
            when (parts[0]) {
                "L" -> addLine(parts.drop(1).joinToString("\t"))
                "T" -> {
                    val dataRows = parts.getOrNull(1)?.toIntOrNull() ?: continue
                    val saved = parts.drop(2)
                    if (dataRows in 1..50) addTable(dataRows, saved)
                }
            }
        }
    }

    private class Parser(
        private val s: String,
        private val vars: Map<String, Double>,
        private val cells: (String) -> Double,
        private val degrees: Boolean
    ) {
        private var i = 0

        fun parse(): Double {
            val v = expression()
            if (i < s.length) throw IllegalArgumentException("inattendu: ${s[i]}")
            return v
        }

        private fun angle(x: Double): Double =
            if (degrees) Math.toRadians(x) else x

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
            while (i < s.length && (s[i] == '×' || s[i] == '÷' || s[i] == '*' || s[i] == '/')) {
                val op = s[i++]
                val r = unary()
                v = if (op == '×' || op == '*') v * r else {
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
                c == '√' -> {
                    i++
                    val x = if (i < s.length && s[i] == '(') parenthesized() else postfix()
                    if (x < 0) throw ArithmeticException("√")
                    Math.sqrt(x)
                }
                c == '(' -> parenthesized()
                c.isLetter() -> identifier()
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

        private fun identifier(): Double {
            val start = i
            while (i < s.length && s[i].isLetterOrDigit()) i++
            val id = s.substring(start, i)
            if (i < s.length && s[i] == '(') {
                i++
                val args = mutableListOf<Double>()
                if (i < s.length && s[i] != ')') {
                    while (true) {
                        val refStart = i
                        while (i < s.length && (s[i].isLetterOrDigit() || s[i] == ':')) i++
                        val token = s.substring(refStart, i)
                        val next = if (i < s.length) s[i] else ')'
                        val refs = token.split(':')
                        val isRef = refs.size == 1 && refs[0].matches(Regex("[a-hA-H]\\d+"))
                        val isRange = refs.size == 2 && refs.all { it.matches(Regex("[a-hA-H]\\d+")) }
                        if ((isRef || isRange) && (next == ';' || next == ')')) {
                            if (isRange) args.addAll(rangeValues(token))
                            else args.add(cells(token.lowercase(Locale.US)))
                        } else {
                            i = refStart
                            args.add(expression())
                        }
                        if (i < s.length && s[i] == ';') {
                            i++
                            continue
                        }
                        break
                    }
                }
                if (i >= s.length || s[i] != ')') throw IllegalArgumentException(") attendue")
                i++
                return applyFunc(id.lowercase(Locale.US), args)
            }
            if (id.matches(Regex("[a-hA-H]\\d+"))) return cells(id.lowercase(Locale.US))
            return vars[id.lowercase(Locale.US)]
                ?: throw IllegalArgumentException("inconnu: $id")
        }

        private fun rangeValues(token: String): List<Double> {
            val parts = token.split(':')
            val (c1, r1) = parseRef(parts[0])
            val (c2, r2) = parseRef(parts[1])
            val out = mutableListOf<Double>()
            if (c1 == c2) {
                for (r in minOf(r1, r2)..maxOf(r1, r2)) out.add(cells("$c1$r"))
            } else if (r1 == r2) {
                for (c in minOf(c1, c2)..maxOf(c1, c2)) out.add(cells("$c$r1"))
            } else {
                throw IllegalArgumentException("plage invalide: $token")
            }
            return out
        }

        private fun parseRef(ref: String): Pair<Char, Int> {
            val t = ref.lowercase(Locale.US)
            return t[0] to t.substring(1).toInt()
        }

        private fun single(args: List<Double>): Double =
            if (args.size == 1) args[0] else throw IllegalArgumentException("un argument attendu")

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

        private fun applyFunc(name: String, args: List<Double>): Double = when (name) {
            "somme" -> args.sum()
            "moyenne" -> if (args.isEmpty()) 0.0 else args.sum() / args.size
            "min" -> args.minOrNull() ?: 0.0
            "max" -> args.maxOrNull() ?: 0.0
            "nb" -> args.size.toDouble()
            "abs" -> Math.abs(single(args))
            "sin" -> Math.sin(angle(single(args)))
            "cos" -> Math.cos(angle(single(args)))
            "tan" -> Math.tan(angle(single(args)))
            "ln" -> {
                val x = single(args)
                if (x <= 0) throw ArithmeticException("ln")
                Math.log(x)
            }
            "log" -> {
                val x = single(args)
                if (x <= 0) throw ArithmeticException("log")
                Math.log10(x)
            }
            "sqrt" -> {
                val x = single(args)
                if (x < 0) throw ArithmeticException("√")
                Math.sqrt(x)
            }
            else -> throw IllegalArgumentException("fonction inconnue: $name")
        }
    }
}
