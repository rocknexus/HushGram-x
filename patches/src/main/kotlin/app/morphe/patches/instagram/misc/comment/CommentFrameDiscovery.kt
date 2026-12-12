package app.morphe.patches.instagram.misc.comment

import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.instagram.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.instagram.misc.extension.classesLoadingString
import app.morphe.patches.instagram.misc.extension.jumpTargets
import app.morphe.patches.instagram.misc.extension.loadsString
import app.morphe.patches.instagram.misc.extension.patchLog
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableMethodReference

/** HushGram-X: a video's frame, edited, in a photo comment. */
internal const val FRAME_COMMENT = "$EXTENSION_PACKAGE/comment/FrameComment;"
internal const val FRAME_STATUS = "commentFrame"
private const val FRAME_TAPPED = "$FRAME_COMMENT->galleryTapped(Ljava/lang/Object;)Z"
/** Instagram's gallery item, which the comment box takes a picked photo as. */
internal const val MEDIUM = "Lcom/instagram/common/gallery/Medium;"
private const val URI = "Landroid/net/Uri;"
/** What the comment screen logs when its photo button is tapped, just before it asks for the gallery. */
private const val GALLERY_TAP = "ig_comments_photo_gallery_button_tap"
/** Instagram's gallery item constructor from a file: uri, path, id, media type, orientation, duration, two times. */
private val MEDIUM_INIT = ImmutableMethodReference(MEDIUM, "<init>", listOf(URI, STRING, "I", "I", "I", "I", "J", "J"), "V")
/** The gallery item type of a photo. */
private const val PHOTO = 1

/**
 * How the comment screen [screen] takes a photo for a comment: its photo button's tap [tap] (the
 * method logging [GALLERY_TAP] that asks the composer for Instagram's gallery) and [attach], which a
 * photo picked there is handed to. A photo is a [MEDIUM] made from a file, with its size in [width]
 * and [height]. On 457 (386314341) that's `CommentListViewModel;->A1L` and `->A1R(Medium)`, with
 * `Medium;->A0D` and `->A05`.
 */
internal data class FramePlan(
    val screen: String, val tap: Method, val attach: Method, val width: FieldReference, val height: FieldReference,
)

/** The frame comment, or null after the patch log says why, so the rest of Save comment photo still goes in. */
internal fun BytecodePatchContext.frameCommentOrNull(classes: Map<String, ClassDef>): FramePlan? = try {
    findFrameComment(classes)
} catch (unknown: PatchException) {
    patchLog.warning("${unknown.message}. Save comment photo goes in without the video frame in a photo comment.")
    null
}

internal fun BytecodePatchContext.findFrameComment(classes: Map<String, ClassDef>): FramePlan {
    val extension = classes[FRAME_COMMENT] ?: refuse("missing extension boundary $FRAME_COMMENT")
    if (extension.methods.none { "${it.definingClass}->${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" == FRAME_TAPPED &&
            AccessFlags.PUBLIC.isSet(it.accessFlags) && AccessFlags.STATIC.isSet(it.accessFlags) }) {
        refuse("the extension has no public static $FRAME_TAPPED")
    }
    stub(FRAME_COMMENT, "openGallery", listOf(OBJECT), "V")
    stub(FRAME_COMMENT, "attach", listOf(OBJECT, OBJECT), "V")
    stub(FRAME_COMMENT, "medium", listOf(OBJECT, STRING, "I", "I", "I", "J"), OBJECT)

    val screens = classesLoadingString(GALLERY_TAP).map { it.type }.distinct()
    val screenType = screens.singleOrNull() ?: refuse("expected one comment screen logging $GALLERY_TAP, found ${screens.size}")
    val screen = classes[screenType] ?: refuse("missing native class $screenType")
    requirePublic(screen)
    fun instance(method: Method) = !AccessFlags.STATIC.isSet(method.accessFlags) && AccessFlags.PUBLIC.isSet(method.accessFlags)
    val taps = screen.methods.filter { instance(it) && it.parameterTypes.isEmpty() && it.returnType == "V" && loadsString(it, GALLERY_TAP) }
    val tap = taps.singleOrNull() ?: refuse("expected one photo button tap on $screenType, found ${taps.size}")
    if (0 in tap.jumpTargets()) refuse("something jumps to the photo button tap's first instruction")
    val registers = tap.implementation?.registerCount ?: refuse("the photo button tap has no code")
    if (registers < 2) refuse("the photo button tap has no local for the hook")
    val attaches = screen.methods.filter { instance(it) && it.parameterTypes.map(Any::toString) == listOf(MEDIUM) && it.returnType == "V" }
    val attach = attaches.singleOrNull() ?: refuse("expected one way to add a gallery photo on $screenType, found ${attaches.size}")

    val medium = classes[MEDIUM] ?: refuse("missing native class $MEDIUM")
    requirePublic(medium)
    medium.methods.singleOrNull {
        it.name == "<init>" && it.parameterTypes.map(Any::toString) == MEDIUM_INIT.parameterTypes && AccessFlags.PUBLIC.isSet(it.accessFlags)
    } ?: refuse("$MEDIUM has no public constructor from a file")
    val (width, height) = mediumSize(medium)
    requirePublicField(medium, width)
    requirePublicField(medium, height)
    return FramePlan(screenType, tap, attach, width, height)
}

/**
 * The gallery item's width and height fields, from its aspect ratio: the one instance method answering
 * a float with nothing that reads exactly two int fields of the item and divides, width over height.
 */
private fun mediumSize(medium: ClassDef): Pair<FieldReference, FieldReference> {
    val ratios = medium.methods.mapNotNull { method ->
        if (AccessFlags.STATIC.isSet(method.accessFlags) || method.parameterTypes.isNotEmpty() || method.returnType != "F") return@mapNotNull null
        val code = method.implementation?.instructions?.toList() ?: return@mapNotNull null
        if (code.none { it.opcode == Opcode.DIV_FLOAT || it.opcode == Opcode.DIV_FLOAT_2ADDR }) return@mapNotNull null
        val reads = code.filter { it.opcode == Opcode.IGET }.map { (it as ReferenceInstruction).reference as FieldReference }
            .filter { it.definingClass == MEDIUM && it.type == "I" }.distinctBy { it.name }
        if (reads.size == 2) reads[0] to reads[1] else null
    }
    return ratios.singleOrNull() ?: refuse("expected one aspect ratio on $MEDIUM reading its size, found ${ratios.size}")
}

internal fun BytecodePatchContext.applyFrameComment(plan: FramePlan) {
    val tap = mutableClassDefBy(plan.screen).methods.single {
        it.name == plan.tap.name && it.parameterTypes.isEmpty() && it.returnType == "V"
    }
    tap.addInstructionsWithLabels(
        0,
        """
            invoke-static { p0 }, $FRAME_TAPPED
            move-result v0
            if-eqz v0, :instagram
            return-void
        """,
        ExternalLabel("instagram", tap.getInstruction(0)),
    )
    replace(stub(FRAME_COMMENT, "openGallery", listOf(OBJECT), "V"), 1, """
        check-cast p0, ${plan.screen}
        invoke-virtual { p0 }, ${plan.screen}->${plan.tap.name}()V
        return-void
    """)
    replace(stub(FRAME_COMMENT, "attach", listOf(OBJECT, OBJECT), "V"), 2, """
        check-cast p0, ${plan.screen}
        check-cast p1, $MEDIUM
        invoke-virtual { p0, p1 }, ${plan.screen}->${plan.attach.name}($MEDIUM)V
        return-void
    """)
    // Locals v0-v10 hold the constructor's arguments in a row; the parameters follow in v11-v17.
    replace(stub(FRAME_COMMENT, "medium", listOf(OBJECT, STRING, "I", "I", "I", "J"), OBJECT), 18, """
        new-instance v0, $MEDIUM
        move-object/from16 v1, p0
        check-cast v1, $URI
        move-object/from16 v2, p1
        move/from16 v3, p2
        const/4 v4, $PHOTO
        const/4 v5, 0x0
        const/4 v6, 0x0
        move-wide/from16 v7, p5
        move-wide/from16 v9, p5
        invoke-direct/range { v0 .. v10 }, $MEDIUM_INIT
        move/from16 v1, p3
        iput v1, v0, ${plan.width.definingClass}->${plan.width.name}:I
        move/from16 v1, p4
        iput v1, v0, ${plan.height.definingClass}->${plan.height.name}:I
        return-object v0
    """)
}
