/*
 * Copyright 2026 HushGram contributors
 * https://github.com/SysAdminDoc/HushGram
 */
package app.morphe.patches.instagram.share

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patcher.patch.PatchException
import app.morphe.patches.instagram.FixtureDex
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Pinning people on the share sheet: the target's id is written into the extension, the sheet's
 * people go through the extension before its adapter gets them, and each avatar goes to the
 * extension right after either of its long press sets.
 */
class SharePinsHookTest {
    @Test
    fun theHooksAreInTheExtension() {
        val declared = ExtensionDex.classDef(SHARE_PINS).methods
            .filter { AccessFlags.PUBLIC.isSet(it.accessFlags) && AccessFlags.STATIC.isSet(it.accessFlags) }
            .map { "${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" }
        for (hook in listOf(SHARE_PINS_ORDER, SHARE_PINS_ROW, "$SHARE_PINS->key(Ljava/lang/Object;)Ljava/lang/String;")) {
            assertTrue("$hook is not in the extension: $declared", hook.substringAfter("->") in declared)
        }
    }

    @Test
    fun theDeclaredBuildPinsPeople() {
        val bundle = Fixtures.files { it.extension == "apks" && it.name.contains("-${Fixtures.VERSION}-") }.first()
        val classes = classes(bundle)
        val context = PatchContexts.of(classes)
        PatchContexts.add(context, ExtensionDex.classDef(SHARE_PINS))

        val sites = runCatching { context.findSharePins() }.getOrElse { throw AssertionError("${bundle.name}: ${it.message}", it) }
        val stockList = stock(classes, sites.list.method).code()
        val stockRow = stock(classes, sites.row.method).code()
        val (group, single) = sites.row.group to sites.row.single
        assertEquals("the group's set and the no-group set", listOf(SET, SET), listOf(stockRow[group].ref(), stockRow[single].ref()))
        assertEquals("both set the same avatar", sites.row.avatar, (stockRow[single] as FiveRegisterInstruction).registerC)

        context.hookSharePins(sites)

        val key = context.mutableClassDefBy(SHARE_PINS).methods.single { it.name == "key" }.code()
        assertEquals("the id casts to the target first", listOf(Opcode.CHECK_CAST, PIN_TARGET), listOf(key[0].opcode, key[0].ref()))
        assertEquals("then reads Instagram's id and answers it", listOf(sites.key.id.toString(), Opcode.MOVE_RESULT_OBJECT, Opcode.RETURN_OBJECT),
            listOf(key[1].ref(), key[2].opcode, key[3].opcode))

        val list = context.mutableClassDefBy(sites.list.method.definingClass).methods
            .single { it.name == sites.list.method.name && it.parameterTypes.map(CharSequence::toString) == sites.list.method.parameterTypes.map(CharSequence::toString) }.code()
        val order = list[0] as RegisterRangeInstruction
        assertEquals("the people go through the extension first", listOf(SHARE_PINS_ORDER, sites.list.list, 1),
            listOf(list[0].ref(), order.startRegister, order.registerCount))
        assertEquals("and the answer takes their place", listOf(Opcode.MOVE_RESULT_OBJECT, sites.list.list),
            listOf(list[1].opcode, (list[1] as OneRegisterInstruction).registerA))
        assertEquals("the rest of the setter is Instagram's", stockList.shapes(), list.drop(2).shapes())

        val row = context.mutableClassDefBy(sites.row.method.definingClass).methods
            .single { it.name == sites.row.method.name && it.parameterTypes.map(CharSequence::toString) == sites.row.method.parameterTypes.map(CharSequence::toString) }.code()
        val calls = row.indices.filter { row[it].ref() == SHARE_PINS_ROW }
        assertEquals("one call after each set", listOf(group + 1, single + 2), calls)
        for (at in calls) {
            assertEquals("right after a set", SET, row[at - 1].ref())
            val call = row[at] as FiveRegisterInstruction
            assertEquals("hands over the avatar and its target", listOf(sites.row.avatar, sites.row.target), listOf(call.registerC, call.registerD))
        }
        assertEquals("the rest of the binder is Instagram's", stockRow.shapes(), row.filterIndexed { i, _ -> i !in calls }.shapes())
    }

    /** A build without the share sheet leaves the rest of the share sheet patch to go in, with nothing written. */
    @Test
    fun aBuildWithoutTheSheetGoesInWithoutPins() {
        val context = PatchContexts.of(emptyList())
        val refusal = assertThrows(PatchException::class.java) { context.findSharePins() }
        assertTrue(refusal.message.orEmpty().contains("isn't in this Instagram"))
        assertNull(context.findSharePinsOrWarn())
    }

    /**
     * The target type, the sheet, and every class calling the target's is-a-group check that also sets a
     * long press: what the finders read.
     */
    private fun classes(bundle: File): List<ClassDef> {
        val kept = FixtureDex.classes(bundle, setOf(PIN_TARGET, SHARE_SHEET))
        val target = kept[PIN_TARGET] ?: throw AssertionError("${bundle.name} has no $PIN_TARGET")
        val isGroup = PatchContexts.of(listOf(target)).findPinKey().isGroup.toString()
        val binders = mutableListOf<ClassDef>()
        FixtureDex.forEach(bundle) { dex ->
            for (classDef in dex.classes) {
                if (classDef.type in kept) continue
                val calls = classDef.methods.flatMap { it.code() }.mapNotNull { it.ref() }
                if (isGroup in calls && SET in calls) binders += ImmutableClassDef.of(classDef)
            }
        }
        return kept.values + binders
    }

    private fun stock(classes: List<ClassDef>, method: Method): Method = classes.single { it.type == method.definingClass }.methods
        .single { it.name == method.name && it.parameterTypes.map(CharSequence::toString) == method.parameterTypes.map(CharSequence::toString) }

    private fun Method.code(): List<Instruction> = implementation?.instructions?.toList() ?: emptyList()

    private fun Instruction.ref(): String? = ((this as? ReferenceInstruction)?.reference)?.toString()

    private fun List<Instruction>.shapes() = map { "${it.opcode} ${it.ref().orEmpty()}" }

    private companion object {
        const val SET = "Landroid/view/View;->setOnLongClickListener(Landroid/view/View\$OnLongClickListener;)V"
    }
}
