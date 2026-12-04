package app.morphe.patches.instagram.misc.comment

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.instagram.FixtureDex
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * HushGram-X's Find in GIF search: on the declared build, the comment screen's request to open
 * Instagram's GIF search with a term typed is found, and the bridge makes that same request.
 */
class CommentGifSearchHookTest {
    @Test
    fun theBridgeIsInTheExtension() {
        val declared = ExtensionDex.classDef(GIF_SEARCH).methods.map { "${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" }
        assertTrue("open is not in the extension: $declared", "open(Ljava/lang/Object;Ljava/lang/String;)V" in declared)
    }

    @Test
    fun theDeclaredBuildOpensGifSearchWithATerm() {
        val bundle = Fixtures.files { it.extension == "apks" && it.name.contains("-${Fixtures.VERSION}-") }.first()
        val pool = linkedMapOf<String, ClassDef>()
        FixtureDex.forEach(bundle) { dex ->
            for (classDef in dex.classes) if (classDef.type.startsWith("Lcom/instagram/comments/")) pool.putIfAbsent(classDef.type, classDef)
        }
        // The effect, its entry point and the flow it's emitted on, as the screen names them.
        val screen = pool[SCREEN] ?: throw AssertionError("${bundle.name} has no $SCREEN")
        val referenced = screen.methods.flatMap { method -> method.implementation?.instructions?.toList().orEmpty() }
            .mapNotNull { (it as? ReferenceInstruction)?.reference?.toString() }
            .flatMap { reference -> Regex("L[^;()]+;").findAll(reference).map { it.value }.toList() }.toSet()
        FixtureDex.classes(bundle, referenced - pool.keys).values.forEach { pool.putIfAbsent(it.type, it) }
        val context = PatchContexts.of(pool.values)
        PatchContexts.add(context, ExtensionDex.classDef(GIF_SEARCH))
        val classes = pool + (GIF_SEARCH to ExtensionDex.classDef(GIF_SEARCH))

        val plan = runCatching { discovering("Save comment photo") { context.findGifSearch(SCREEN, classes) } }
            .getOrElse { throw AssertionError("${bundle.name}: ${it.message}", it) }
        assertEquals("the effect", "LX/0Dj4;", plan.effect)
        assertEquals("its entry point", "LX/014U;", plan.entry.definingClass)
        assertEquals("the term", "Ljava/lang/String;", plan.termField.type)
        assertEquals("the screen's own flow", SCREEN, plan.effects.definingClass)

        context.applyGifSearch(plan)
        val open = context.mutableClassDefBy(GIF_SEARCH).methods.single { it.name == "open" }
        val code = open.implementation!!.instructions.toList()
        assertEquals(listOf(Opcode.CHECK_CAST, Opcode.NEW_INSTANCE, Opcode.INVOKE_DIRECT, Opcode.SGET_OBJECT, Opcode.IPUT_OBJECT,
            Opcode.IPUT_OBJECT, Opcode.IGET_OBJECT, Opcode.INVOKE_INTERFACE, Opcode.RETURN_VOID), code.map { it.opcode })
        assertEquals(plan.emit.toString(), (code[7] as ReferenceInstruction).reference.toString())
    }

    private companion object {
        const val SCREEN = "Lcom/instagram/comments/mvvm/viewmodel/CommentListViewModel;"
    }
}
