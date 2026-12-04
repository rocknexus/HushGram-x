/*
 * Copyright 2026 HushGram contributors
 * https://github.com/SysAdminDoc/HushGram
 */
package app.morphe.patches.instagram.share

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.instagram.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.instagram.misc.extension.classesCalling
import app.morphe.patches.instagram.misc.extension.jumpTargets
import app.morphe.patches.instagram.misc.extension.patchLog
import app.morphe.util.ControlFlow
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableMethodReference

private const val PINS_PATCH = "Hide group buttons on the share sheet"

internal const val SHARE_PINS = "$EXTENSION_PACKAGE/share/SharePins;"
internal const val SHARE_PINS_ORDER = "$SHARE_PINS->order(Ljava/util/List;)Ljava/util/List;"
internal const val SHARE_PINS_ROW = "$SHARE_PINS->row(Landroid/view/View;Ljava/lang/Object;)V"
private const val SHARE_PINS_KEY = "key"

/** A person or chat the share sheet can send to. A kept name. */
internal const val PIN_TARGET = "Lcom/instagram/model/direct/DirectShareTarget;"

/** One person a target sends to, which the target's id reads the user id of. A kept name. */
internal const val PENDING_RECIPIENT = "Lcom/instagram/pendingmedia/model/recipients/PendingRecipient;"

private const val LIST = "Ljava/util/List;"
private const val VIEW = "Landroid/view/View;"
private const val SET_LONG_CLICK = "setOnLongClickListener"
private const val LONG_CLICK_LISTENER = "Landroid/view/View\$OnLongClickListener;"
private const val HASH_CODE = "Ljava/lang/Object;->hashCode()I"
private const val VALUE_OF_INT = "Ljava/lang/String;->valueOf(I)Ljava/lang/String;"

/**
 * The target's id: the one `()String` method of [PIN_TARGET] that reads its one person's user id
 * (a cast to [PENDING_RECIPIENT]) and, with neither a person nor a thread, falls back to the object's
 * own hash code as text. [isGroup] is the `()Z` it asks first, whether the target is a group, which
 * the share sheet's avatars also ask before giving a group its long press.
 */
internal class PinKey(val id: MethodReference, val isGroup: MethodReference)

/** Where the share sheet hands its people to the adapter: the method, and the register of its list. */
internal class PinList(val method: Method, val list: Int)

/**
 * Where an avatar on the share sheet gets its long press: the binder, the indexes of its two
 * [SET_LONG_CLICK] calls (the group's do-nothing listener, and none for anyone else), and the
 * registers holding the avatar and its target at both.
 */
internal class PinRow(val method: Method, val group: Int, val single: Int, val avatar: Int, val target: Int)

internal class PinSites(val key: PinKey, val list: PinList, val row: PinRow)

/**
 * What pinning people on the share sheet needs, proved before anything changes. Fails when any of it
 * isn't there exactly once, since that's an update this patch hasn't seen.
 */
internal fun BytecodePatchContext.findSharePins(): PinSites {
    val key = findPinKey()
    val list = findPinList()
    val row = findPinRow(key.isGroup)
    requirePinsExtension()
    return PinSites(key, list, row)
}

/** The sites, or null with a warning, so the rest of the patch still goes in. */
internal fun BytecodePatchContext.findSharePinsOrWarn(): PinSites? = try {
    findSharePins()
} catch (refusal: PatchException) {
    patchLog.warning("${refusal.message}. $PINS_PATCH goes in without pinning people on the share sheet.")
    null
}

internal fun BytecodePatchContext.findPinKey(): PinKey {
    val target = classDefByOrNull(PIN_TARGET) ?: pinRefuse("$PIN_TARGET isn't in this Instagram")
    val ids = target.methods.filter { method ->
        !method.isStatic() && method.parameterTypes.isEmpty() && method.returnType == "Ljava/lang/String;" &&
            method.code().let { code ->
                code.any { it.opcode == Opcode.CHECK_CAST && (it.reference() as? TypeReference)?.type == PENDING_RECIPIENT } &&
                    code.any { it.reference()?.toString() == HASH_CODE } &&
                    code.any { it.reference()?.toString() == VALUE_OF_INT }
            }
    }
    val id = ids.singleOrNull() ?: pinRefuse("expected one id of $PIN_TARGET falling back to its hash code, found ${ids.size}")
    val first = id.code().firstOrNull()
    val isGroup = (first?.takeIf { it.opcode == Opcode.INVOKE_VIRTUAL }?.reference() as? MethodReference)?.takeIf {
        it.definingClass == PIN_TARGET && it.parameterTypes.isEmpty() && it.returnType == "Z"
    } ?: pinRefuse("$PIN_TARGET->${id.name} doesn't open by asking whether the target is a group")
    return PinKey(id.reference(PIN_TARGET), isGroup)
}

/**
 * The one static method of the share sheet taking the sheet, six lists and a boolean, which hands
 * the people it shows before you search, and each of its other sections, to its adapter. The first
 * list is the people.
 */
internal fun BytecodePatchContext.findPinList(): PinList {
    val sheet = classDefByOrNull(SHARE_SHEET) ?: pinRefuse("$SHARE_SHEET isn't in this Instagram")
    val shape = listOf(SHARE_SHEET) + List(6) { LIST } + "Z"
    val setters = sheet.methods.filter {
        it.isStatic() && it.returnType == "V" && it.parameterTypes.map(CharSequence::toString) == shape
    }
    val setter = setters.singleOrNull() ?: pinRefuse("expected one method of $SHARE_SHEET handing six lists to its adapter, found ${setters.size}")
    if (0 in setter.jumpTargets()) pinRefuse("something jumps back to the start of $SHARE_SHEET->${setter.name}")
    // Eight parameter registers end the frame: the sheet, the six lists and the boolean.
    val list = setter.implementation!!.registerCount - shape.size + 1
    return PinList(setter, list)
}

/**
 * The avatar binder: in a class calling [isGroup] and [SET_LONG_CLICK], the one place that asks
 * [isGroup] of a target and, when yes, gives the avatar a new listener made with that target
 * (`if-eqz` past `invoke-direct <init>(Object, Object, int)` and the set), and when no, sets the
 * avatar's listener to none and goes back to right after the first set. Both sets name the same
 * avatar register, and the target's register isn't written between the ask and either set.
 */
internal fun BytecodePatchContext.findPinRow(isGroup: MethodReference): PinRow {
    val classes = classesCalling(PIN_TARGET, isGroup.name, emptyList(), "Z")
        .filter { classDef -> classDef.methods.any { method -> method.code().any { it.setsLongClick() } } }
    val found = classes.flatMap { classDef -> classDef.methods.mapNotNull { method -> pinRowIn(method, isGroup) } }
    return found.singleOrNull() ?: pinRefuse("expected one share sheet avatar giving a group its long press, found ${found.size}")
}

private fun pinRowIn(method: Method, isGroup: MethodReference): PinRow? {
    val code = method.code()
    if (code.isEmpty()) return null
    val flow = ControlFlow.of(method)
    for (ask in code.indices) {
        val call = code[ask]
        if (call.opcode != Opcode.INVOKE_VIRTUAL || call.reference()?.toString() != isGroup.toString()) continue
        val target = (call as FiveRegisterInstruction).registerC
        val result = code.getOrNull(ask + 1) as? OneRegisterInstruction ?: continue
        if (code[ask + 1].opcode != Opcode.MOVE_RESULT) continue
        val branch = code.getOrNull(ask + 2) ?: continue
        if (branch.opcode != Opcode.IF_EQZ || (branch as OneRegisterInstruction).registerA != result.registerA) continue
        // The group's set: a few instructions on, after a listener made with the target.
        val group = (ask + 3..minOf(ask + 7, code.lastIndex)).firstOrNull { code[it].setsLongClick() } ?: continue
        val made = (ask + 3 until group).any { at ->
            val init = code[at]
            init.opcode == Opcode.INVOKE_DIRECT && (init.reference() as? MethodReference)?.let {
                it.name == "<init>" && it.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/Object;", "Ljava/lang/Object;", "I")
            // The listener itself, then what it acts on, then the target: the target is the third register.
            } == true && (init as FiveRegisterInstruction).registerE == target
        }
        if (!made) continue
        val avatar = (code[group] as FiveRegisterInstruction).registerC
        // The other way: the branch's target sets the same avatar's listener and goes back after the first set.
        val single = flow.normal[ask + 2].firstOrNull() ?: continue
        if (!code[single].setsLongClick() || (code[single] as FiveRegisterInstruction).registerC != avatar) continue
        val back = flow.normal[single].singleOrNull() ?: continue
        val goto = code.getOrNull(single + 1)
        val rejoins = back == group + 1 ||
            (back == single + 1 && goto?.opcode?.name?.startsWith("goto") == true && flow.normal[single + 1].singleOrNull() == group + 1)
        if (!rejoins) continue
        // The no-group way jumps straight from the branch to its set, so only the group's way can lose
        // the avatar or the target before the hook reads them.
        if ((ask + 1 until group).any { code[it].writesRegister(target) || code[it].writesRegister(avatar) }) continue
        if (avatar > 15 || target > 15) pinRefuse("${method.definingClass}->${method.name} keeps an avatar or its target past v15")
        // The hook after the no-group set goes in before its goto, which nothing else may jump to.
        if (single + 1 in method.jumpTargets()) continue
        return PinRow(method, group, single, avatar, target)
    }
    return null
}

/** Throws unless the extension has the hooks and the stub the patch writes the target's id into. */
private fun BytecodePatchContext.requirePinsExtension() {
    val extension = classDefByOrNull(SHARE_PINS) ?: pinRefuse("the extension has no $SHARE_PINS")
    for (signature in listOf(SHARE_PINS_ORDER, SHARE_PINS_ROW, "$SHARE_PINS->$SHARE_PINS_KEY(Ljava/lang/Object;)Ljava/lang/String;")) {
        val name = signature.substringAfter("->").substringBefore("(")
        val parameters = signature.substringAfter("(").substringBefore(")")
        val returns = signature.substringAfter(")")
        extension.methods.singleOrNull {
            it.name == name && it.parameterTypes.joinToString("") == parameters && it.returnType == returns &&
                AccessFlags.PUBLIC.isSet(it.accessFlags) && AccessFlags.STATIC.isSet(it.accessFlags)
        } ?: pinRefuse("the extension has no public static $signature")
    }
}

/**
 * Writes the target's id into the extension, hands the share sheet's people to [SHARE_PINS_ORDER]
 * before the adapter gets them, and hands each avatar and its target to [SHARE_PINS_ROW] right after
 * either of its long press sets, the later one first so the earlier one's index holds.
 */
internal fun BytecodePatchContext.hookSharePins(sites: PinSites) {
    val key = mutableClassDefBy(SHARE_PINS).methods.single {
        it.name == SHARE_PINS_KEY && it.parameterTypes.joinToString("") == "Ljava/lang/Object;"
    }
    // The stub has no register but its parameter. Something other than a target fails the cast, which
    // the extension's caller takes as no id.
    key.addInstructions(
        0,
        """
            check-cast p0, $PIN_TARGET
            invoke-virtual { p0 }, ${sites.key.id}
            move-result-object p0
            return-object p0
        """,
    )

    val list = "v${sites.list.list}"
    mutable(sites.list.method).addInstructions(
        0,
        """
            invoke-static/range { $list .. $list }, $SHARE_PINS_ORDER
            move-result-object $list
        """,
    )

    val row = sites.row
    val binder = mutable(row.method)
    for (at in listOf(row.group, row.single).sortedDescending()) {
        binder.addInstructions(at + 1, "invoke-static { v${row.avatar}, v${row.target} }, $SHARE_PINS_ROW")
    }
}

private fun BytecodePatchContext.mutable(method: Method): MutableMethod = mutableClassDefBy(method.definingClass).methods.single {
    it.name == method.name && it.parameterTypes.map(CharSequence::toString) == method.parameterTypes.map(CharSequence::toString) &&
        it.returnType == method.returnType
}

private fun Method.reference(type: String): MethodReference = ImmutableMethodReference(type, name, parameterTypes, returnType)

private fun Method.code(): List<Instruction> = implementation?.instructions?.toList() ?: emptyList()

private fun Method.isStatic() = AccessFlags.STATIC.isSet(accessFlags)

private fun Instruction.reference() = (this as? ReferenceInstruction)?.reference

private fun Instruction.setsLongClick() = opcode == Opcode.INVOKE_VIRTUAL && (reference() as? MethodReference)?.let {
    it.definingClass == VIEW && it.name == SET_LONG_CLICK && it.parameterTypes.map(CharSequence::toString) == listOf(LONG_CLICK_LISTENER)
} == true

/** Whether this writes [register], or the pair starting below it for a wide write. */
private fun Instruction.writesRegister(register: Int): Boolean {
    if (!opcode.setsRegister() || this !is OneRegisterInstruction) return false
    return registerA == register || (opcode.setsWideRegister() && registerA + 1 == register)
}

private fun pinRefuse(detail: String): Nothing = throw PatchException("$PINS_PATCH: $detail")
