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
 * HushGram-X's video frame in a photo comment: on the declared build, the comment screen's photo
 * button tap and its way to add a gallery photo are found, and so are the gallery item's size fields.
 */
class CommentFrameHookTest {
    @Test
    fun theBridgesAreInTheExtension() {
        val declared = ExtensionDex.classDef(FRAME_COMMENT).methods.map { "${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" }
        for (wanted in listOf("galleryTapped(Ljava/lang/Object;)Z", "openGallery(Ljava/lang/Object;)V",
                "attach(Ljava/lang/Object;Ljava/lang/Object;)V", "medium(Ljava/lang/Object;Ljava/lang/String;IIIJ)Ljava/lang/Object;")) {
            assertTrue("$wanted is not in the extension: $declared", wanted in declared)
        }
    }

    @Test
    fun theDeclaredBuildTakesAFrameAsAGalleryPhoto() {
        val bundle = Fixtures.files { it.extension == "apks" && it.name.contains("-${Fixtures.VERSION}-") }.first()
        val pool = linkedMapOf<String, ClassDef>()
        FixtureDex.classes(bundle, setOf(SCREEN, MEDIUM)).values.forEach { pool.putIfAbsent(it.type, it) }
        val context = PatchContexts.of(pool.values)
        PatchContexts.add(context, ExtensionDex.classDef(FRAME_COMMENT))
        val classes = pool + (FRAME_COMMENT to ExtensionDex.classDef(FRAME_COMMENT))

        val plan = runCatching { discovering("Save comment photo") { context.findFrameComment(classes) } }
            .getOrElse { throw AssertionError("${bundle.name}: ${it.message}", it) }
        assertEquals("the screen", SCREEN, plan.screen)
        assertEquals("the photo button tap", "A1L", plan.tap.name)
        assertEquals("the photo's way in", "A1R", plan.attach.name)
        assertEquals("the width", "A0D", plan.width.name)
        assertEquals("the height", "A05", plan.height.name)

        context.applyFrameComment(plan)
        val tap = context.mutableClassDefBy(SCREEN).methods.single { it.name == "A1L" && it.parameterTypes.isEmpty() }
        val first = tap.implementation!!.instructions.first()
        assertEquals(Opcode.INVOKE_STATIC, first.opcode)
        assertTrue("${(first as ReferenceInstruction).reference}".startsWith(FRAME_COMMENT))
        val medium = context.mutableClassDefBy(FRAME_COMMENT).methods.single { it.name == "medium" }
        val code = medium.implementation!!.instructions.toList()
        assertEquals(Opcode.NEW_INSTANCE, code.first().opcode)
        assertEquals(2, code.count { it.opcode == Opcode.IPUT })
        assertEquals(Opcode.RETURN_OBJECT, code.last().opcode)
    }

    private companion object {
        const val SCREEN = "Lcom/instagram/comments/mvvm/viewmodel/CommentListViewModel;"
    }
}
