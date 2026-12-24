import dev.zain.znkeyboard.pinyin.EnglishWords
import dev.zain.znkeyboard.pinyin.PinyinDictionary
import dev.zain.znkeyboard.pinyin.PinyinEngine
import dev.zain.znkeyboard.pinyin.PinyinLanguageModel
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import kotlin.system.exitProcess

/** Checks the everyday words, dishes and English words offered while typing pinyin, and their load time. */
fun main(args: Array<String>) {
    val dict = File(args[0])
    val model = RandomAccessFile(args[1], "r").use { PinyinLanguageModel.load(it.channel.map(FileChannel.MapMode.READ_ONLY, 0, it.length())) }
    val dictionary = dict.bufferedReader().use { PinyinDictionary.load(it, emptySet()) }
    dictionary.languageModel = model
    val start = System.nanoTime()
    dict.resolveSibling("trade.tsv").bufferedReader().use { dictionary.addWords(it) }
    dict.resolveSibling("everyday.tsv").bufferedReader().use { dictionary.addWords(it, PinyinDictionary.WordList.Everyday) }
    println("word lists loaded in ${(System.nanoTime() - start) / 1_000_000} ms")
    val english = EnglishWords(dict.resolveSibling("english.txt").readLines().filter { it.isNotBlank() })
    fun found(input: String) = english.merge(input, PinyinEngine.candidates(input, dictionary), dictionary).map { it.text }
    var failed = 0
    fun check(input: String, text: String, within: Int) {
        val list = found(input)
        val rank = list.indexOf(text) + 1
        val ok = rank in 1..within
        if (!ok) failed++
        println("${if (ok) "ok  " else "FAIL"} $input → $text at $rank (≤$within)   ${list.take(6)}")
    }
    // Everyday words by their initials, and dishes in full.
    check("wa", "晚安", 6); check("cf", "吃饭", 3); check("dc", "打车", 4); check("xb", "下班", 4); check("hd", "好的", 3)
    check("yanju", "盐焗", 8); check("maoxuewang", "毛血旺", 2); check("guobaorou", "锅包肉", 2); check("ganchaoniuhe", "干炒牛河", 2)
    // Common words the bonus must not push down.
    check("sj", "时间", 3); check("gj", "国家", 5); check("dd", "订单", 5); check("fh", "发货", 5); check("kh", "客户", 5); check("cp", "产品", 5); check("bj", "报价", 5)
    // English: capitals, short words, and Chinese that must stay first.
    check("anthropic", "Anthropic", 1); check("iphone", "iPhone", 1); check("invoice", "invoice", 1); check("url", "URL", 1)
    check("diy", "第一", 1); check("change", "嫦娥", 3)
    val chinese = found("women").first()
    if (chinese != "我们") { failed++; println("FAIL women → $chinese") }
    if (found("anthropic").getOrNull(1) != "anthropic") { failed++; println("FAIL typed letters are not offered after Anthropic") }
    if (failed > 0) { println("$failed failed"); exitProcess(1) }
    println("all passed")
}
