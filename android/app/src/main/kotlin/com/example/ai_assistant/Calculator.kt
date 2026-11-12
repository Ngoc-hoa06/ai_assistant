package com.example.ai_assistant

import kotlin.math.pow
import kotlin.math.sqrt

/** Máy tính đơn giản: + - × ÷ ^, ngoặc, phần trăm, căn, bình phương. Đầu vào đã bỏ dấu. */
object Calculator {
    fun tryEvaluate(p: String): String? {
        var s = " $p "
        // "20 phan tram cua 350" / "20% cua 350"
        Regex("(\\d+(?:[.,]\\d+)?)\\s*(?:%|phan tram)\\s*(?:cua|of)\\s*(\\d+(?:[.,]\\d+)?)").find(s)?.let { m ->
            val v = m.groupValues[1].replace(',', '.').toDouble() / 100 * m.groupValues[2].replace(',', '.').toDouble()
            return format(v)
        }
        s = s.replace(Regex("\\b(tinh giup toi|tinh giup|tinh|bang bao nhieu|bang may|la bao nhieu|ket qua|calculate|what is|whats|equals?)\\b"), " ")
            .replace(Regex("\\bcan bac hai (cua )?|\\bcan (cua )?|\\bsquare root of\\b"), " sqrt ")
            .replace(Regex("\\b(binh phuong|squared)\\b"), " ^ 2 ")
            .replace(Regex("\\b(lap phuong|cubed)\\b"), " ^ 3 ")
            .replace(Regex("\\b(cong|plus)\\b"), " + ").replace(Regex("\\b(tru|minus)\\b"), " - ")
            .replace(Regex("\\b(nhan voi|nhan|times|multiplied by)\\b"), " * ").replace(Regex("(?<=\\d)\\s*[x×]\\s*(?=\\d)"), " * ")
            .replace(Regex("\\b(chia cho|chia|divided by)\\b"), " / ").replace("÷", " / ")
            .replace(Regex("\\b(mu|luy thua)\\b"), " ^ ")
            .replace(Regex("(\\d),(\\d)"), "$1.$2")
        val tokens = Regex("sqrt|\\d+(?:\\.\\d+)?|[-+*/^()]").findAll(s).map { it.value }.toList()
        val leftover = Regex("sqrt|\\d+(?:\\.\\d+)?|[-+*/^()]|\\s").replace(s, "")
        if (leftover.isNotEmpty() || tokens.size < 2) return null
        if (tokens.none { it in listOf("+", "-", "*", "/", "^", "sqrt") }) return null
        return try { format(Parser(tokens).parse()) } catch (_: Exception) { null }
    }

    private fun format(v: Double): String =
        if (v.isNaN() || v.isInfinite()) "không xác định" else if (v == Math.rint(v) && kotlin.math.abs(v) < 1e15) v.toLong().toString()
        else "%.4f".format(v).trimEnd('0').trimEnd('.').replace('.', ',')

    private class Parser(val t: List<String>) {
        var i = 0
        fun parse(): Double { val v = expr(); if (i != t.size) error("rest"); return v }
        fun expr(): Double { var v = term(); while (i < t.size && (t[i] == "+" || t[i] == "-")) { val op = t[i++]; val r = term(); v = if (op == "+") v + r else v - r }; return v }
        fun term(): Double { var v = power(); while (i < t.size && (t[i] == "*" || t[i] == "/")) { val op = t[i++]; val r = power(); v = if (op == "*") v * r else v / r }; return v }
        fun power(): Double { val b = unary(); if (i < t.size && t[i] == "^") { i++; return b.pow(power()) }; return b }
        fun unary(): Double = when {
            i < t.size && t[i] == "-" -> { i++; -unary() }
            i < t.size && t[i] == "sqrt" -> { i++; sqrt(unary()) }
            else -> atom()
        }
        fun atom(): Double {
            if (i >= t.size) error("end")
            val x = t[i++]
            if (x == "(") { val v = expr(); if (i >= t.size || t[i++] != ")") error(")"); return v }
            return x.toDouble()
        }
    }
}
