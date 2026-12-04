package app.morphe.patches.instagram.misc.comment

import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patches.instagram.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.instagram.misc.extension.patchLog
import app.morphe.util.ControlFlow
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableFieldReference
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableMethodReference

/** HushGram-X: Find in GIF search, the comment menu row that opens Instagram's GIF search on a comment GIF's name. */
internal const val GIF_SEARCH = "$EXTENSION_PACKAGE/comment/CommentGifSearch;"
internal const val GIF_SEARCH_STATUS = "commentGifSearch"
private const val GIF_SEARCH_OPEN = "open"
private const val CONTEXT = "Landroid/content/Context;"
private const val USER_SESSION = "Lcom/instagram/common/session/UserSession;"
private const val FUNCTION1 = "Lkotlin/jvm/functions/Function1;"
private const val ENUM = "Ljava/lang/Enum;"
/** Where the comment composer's screens live, the classes that open the GIF picker for an effect. */
private const val COMMENTS = "Lcom/instagram/comments/"

/**
 * How the comment screen asks its composer to open Instagram's GIF search with a search term
 * already typed: it makes an [effect] holding an [entryField] (taken from [entry]) and the term in
 * [termField], and hands it to [emit] on its [effects] flow. The composer collects that flow and
 * opens the GIF picker, searched for the term, and a GIF picked there is sent as a comment the
 * stock way. On 457 (386314341) that's `LX/0Dj4;` made in `CommentListViewModel;->A1Q` and
 * opened by `CommentComposerSectionKt$ComposerEffects$1$1$2` through `LX/0NgQ;->A01`.
 */
internal data class GifSearchPlan(
    val screen: String, val effect: String, val init: MethodReference, val entry: FieldReference,
    val entryField: FieldReference, val termField: FieldReference, val effects: FieldReference, val emit: MethodReference,
)

/** Find in GIF search, or null after the patch log says why, so the rest of Save comment photo still goes in. */
internal fun BytecodePatchContext.gifSearchOrNull(reply: GifReplyPlan, classes: Map<String, ClassDef>): GifSearchPlan? = try {
    findGifSearch(reply.select.definingClass, classes)
} catch (unknown: PatchException) {
    patchLog.warning("${unknown.message}. Save comment photo goes in without Find in GIF search.")
    null
}

internal fun BytecodePatchContext.findGifSearch(screenType: String, classes: Map<String, ClassDef>): GifSearchPlan {
    if (GIF_SEARCH !in classes) refuse("missing extension boundary $GIF_SEARCH")
    stub(GIF_SEARCH, GIF_SEARCH_OPEN, listOf(OBJECT, STRING), "V")
    val screen = classes[screenType] ?: refuse("missing native class $screenType")
    requirePublic(screen)
    val openers = gifPickerOpeners(classes)
    if (openers.isEmpty()) refuse("no comment screen opens the GIF picker with a search term")

    val found = screen.methods.flatMap { method -> emitsIn(method, screenType, openers) }
        .distinctBy { "${it.effect} ${it.entry} ${it.effects} ${it.emit}" }
    val plan = found.one("comment screen's effect that opens the GIF picker with a search term")
    val effect = classes[plan.effect] ?: refuse("missing native class ${plan.effect}")
    requirePublic(effect)
    requirePublicField(effect, plan.entryField)
    requirePublicField(effect, plan.termField)
    requirePublicField(screen, plan.effects)
    val entryType = classes[plan.entry.definingClass] ?: refuse("missing native class ${plan.entry.definingClass}")
    requirePublic(entryType)
    requirePublicField(entryType, plan.entry)
    classes[plan.emit.definingClass]?.let(::requirePublic) ?: refuse("missing native class ${plan.emit.definingClass}")
    return plan
}

/**
 * Each type the comment screens open the GIF picker for, with the String field holding the search
 * term: a method that reads that field and hands it, with a Context, a UserSession and the picker's
 * entry point (an enum), to the picker's static opener, whose last parameter is what to do with the
 * GIF picked. Answers the term's field and the entry point's enum by the effect's type.
 */
private fun gifPickerOpeners(classes: Map<String, ClassDef>): Map<String, Pair<FieldReference, String>> {
    val openers = mutableMapOf<String, Pair<FieldReference, String>>()
    for (type in classes.values) {
        if (!type.type.startsWith(COMMENTS)) continue
        for (method in type.methods) {
            val code = method.code()
            for (at in code.indices) {
                val call = code[at].call() ?: continue
                if (code[at].opcode != Opcode.INVOKE_STATIC && code[at].opcode != Opcode.INVOKE_STATIC_RANGE) continue
                val parameters = call.parameters()
                if (call.returnType != "V" || parameters.size != 5 || parameters[0] != CONTEXT || parameters[1] != USER_SESSION ||
                    parameters[3] != STRING || parameters[4] != FUNCTION1) continue
                if (classes[parameters[2]]?.superclass != ENUM) continue
                val term = code[at].arguments()[3]
                val read = code.take(at).lastOrNull { it.writes(term) } ?: continue
                if (read.opcode != Opcode.IGET_OBJECT) continue
                val field = read.field()?.takeIf { it.type == STRING } ?: continue
                openers[field.definingClass] = ImmutableFieldReference.of(field) to parameters[2]
            }
        }
    }
    return openers
}

/**
 * The plans in [method] of the comment screen: a new effect of a type in [openers], made with its
 * no-argument constructor, given an entry point read from a static field and a term, then emitted
 * on a flow the screen keeps in a field of its own.
 */
private fun emitsIn(method: Method, screenType: String, openers: Map<String, Pair<FieldReference, String>>): List<GifSearchPlan> {
    val code = method.code()
    val plans = mutableListOf<GifSearchPlan>()
    for (at in code.indices) {
        if (code[at].opcode != Opcode.NEW_INSTANCE) continue
        val effect = (code[at].reference() as? TypeReference)?.type ?: continue
        val (term, entryType) = openers[effect] ?: continue
        val made = (code[at] as OneRegisterInstruction).registerA
        val window = (at + 1 until minOf(at + 10, code.size))
        val init = window.firstOrNull()?.let { code[it] }?.takeIf {
            it.opcode == Opcode.INVOKE_DIRECT && it.call()?.name == "<init>" && it.arguments() == listOf(made)
        }?.call() ?: continue
        if (init.parameterTypes.isNotEmpty()) continue
        val puts = window.filter { code[it].opcode == Opcode.IPUT_OBJECT && (code[it] as TwoRegisterInstruction).registerB == made }
        val termPut = puts.filter { code[it].field()?.let { field -> field.definingClass == effect && field.name == term.name && field.type == STRING } == true }
            .singleOrNull() ?: continue
        val entryPut = puts.filter { code[it].field()?.let { field -> field.definingClass == effect && field.type == entryType } == true }
            .singleOrNull() ?: continue
        val entryRegister = (code[entryPut] as TwoRegisterInstruction).registerA
        val entryRead = code.take(entryPut).lastOrNull { it.writes(entryRegister) } ?: continue
        if (entryRead.opcode != Opcode.SGET_OBJECT) continue
        val entry = entryRead.field()?.takeIf { it.type == entryType && it.definingClass == entryType } ?: continue
        val emitAt = window.firstOrNull { index ->
            val call = code[index].call()
            code[index].opcode == Opcode.INVOKE_INTERFACE && call != null && call.returnType == "V" &&
                call.parameters() == listOf(OBJECT) && code[index].arguments().getOrNull(1) == made
        } ?: continue
        val emit = code[emitAt].call()!!
        val flow = code[emitAt].arguments()[0]
        // Every write to the flow's register that can reach the emit is the same read of one of the screen's own fields.
        val reads = reachingWrites(method, emitAt, flow).map { code[it] }
        val effects = reads.mapNotNull { it.takeIf { read -> read.opcode == Opcode.IGET_OBJECT }?.field() }
            .filter { it.definingClass == screenType }.distinctBy { it.toString() }
        if (reads.isEmpty() || effects.size != 1 || reads.any { it.opcode != Opcode.IGET_OBJECT } ||
            reads.any { it.field()?.toString() != effects[0].toString() }) continue
        plans += GifSearchPlan(screenType, effect, ImmutableMethodReference.of(init), ImmutableFieldReference.of(entry),
            ImmutableFieldReference.of(code[entryPut].field()!!), term, ImmutableFieldReference.of(effects[0]),
            ImmutableMethodReference.of(emit))
    }
    return plans
}

/**
 * The instructions writing [register] whose value can reach instruction [at] of [method]: a walk back
 * along every path into [at], normal or exceptional, stopping at each write. Empty when a path reaches
 * the method's start without one, as a parameter's value would.
 */
private fun reachingWrites(method: Method, at: Int, register: Int): Set<Int> {
    val flow = try { ControlFlow.of(method) } catch (failure: IllegalArgumentException) {
        return emptySet()
    } catch (failure: ClassCastException) {
        return emptySet()
    }
    val predecessors = Array(flow.instructions.size) { mutableListOf<Int>() }
    for (from in flow.instructions.indices) for (to in flow.normal[from] + flow.exceptional[from]) predecessors[to] += from
    val writes = mutableSetOf<Int>()
    val seen = mutableSetOf<Int>()
    val queue = ArrayDeque(predecessors[at])
    if (queue.isEmpty()) return emptySet()
    while (queue.isNotEmpty()) {
        val index = queue.removeFirst()
        if (!seen.add(index)) continue
        if (flow.instructions[index].writes(register)) {
            writes += index
            continue
        }
        if (predecessors[index].isEmpty()) return emptySet()
        queue += predecessors[index]
    }
    return writes
}

/** Writes the bridge that opens Instagram's GIF search on the comment screen with a term typed. */
internal fun BytecodePatchContext.applyGifSearch(plan: GifSearchPlan) {
    replace(stub(GIF_SEARCH, GIF_SEARCH_OPEN, listOf(OBJECT, STRING), "V"), 4, """
        check-cast p0, ${plan.screen}
        new-instance v0, ${plan.effect}
        invoke-direct { v0 }, ${plan.init}
        sget-object v1, ${plan.entry}
        iput-object v1, v0, ${plan.entryField}
        iput-object p1, v0, ${plan.termField}
        iget-object v1, p0, ${plan.effects}
        invoke-interface { v1, v0 }, ${plan.emit}
        return-void
    """)
}
