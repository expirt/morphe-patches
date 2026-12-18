package org.ungoogled.patches.maps.offline

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.resource.ResourceType
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import org.ungoogled.patches.maps.ui.activityContextHookPatch
import org.ungoogled.patches.maps.ui.mapsId
import org.ungoogled.patches.maps.ui.markPatched
import org.ungoogled.patches.maps.ui.sharedExtensionPatch
import org.ungoogled.patches.shared.Constants.COMPATIBILITY_MAPS

private const val OFFLINE_EXPIRY = "Lorg/ungoogled/ui/OfflineExpiry;"

internal object OfflineRegionStatusFormatFingerprint : Fingerprint(
    returnType = "Ljava/lang/CharSequence;",
    filters = listOf(
        literal(literal = { mapsId(ResourceType.STRING, "OFFLINE_REGION_LIST_STATUS_SAVED").toLong() }),
        fieldAccess(opcode = Opcode.IGET_WIDE, type = "J"),
        methodCall(definingClass = "Landroid/text/format/DateFormat;", name = "getMediumDateFormat"),
    ),
)

@Suppress("unused")
val offlineMapExpiryPatch = bytecodePatch(
    name = "Extend offline maps expiration",
    description = "Extends downloaded offline map expiration dates to 10 years (in both the " +
        "Offline maps UI and Maps' expiration checks) and refreshes local offline cache " +
        "timestamps. Can be turned off on the Customization screen.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_MAPS)
    dependsOn(sharedExtensionPatch, activityContextHookPatch)

    execute {
        markPatched("offlineExpiryPatched")

        val expiryField: FieldReference = OfflineRegionStatusFormatFingerprint.method.let { m ->
            val insns = m.implementation!!.instructions
            val dateFormatIdx = insns.indexOfFirst { insn ->
                insn is ReferenceInstruction &&
                    (insn.reference as? MethodReference)?.let {
                        it.definingClass == "Landroid/text/format/DateFormat;" && it.name == "getMediumDateFormat"
                    } == true
            }
            if (dateFormatIdx <= 0) {
                throw PatchException("DateFormat.getMediumDateFormat not found in offline status formatter")
            }
            val expiryReadIdx = (dateFormatIdx - 1 downTo 0).firstOrNull { idx ->
                val insn = insns[idx]
                insn.opcode == Opcode.IGET_WIDE &&
                    ((insn as? ReferenceInstruction)?.reference as? FieldReference)?.type == "J"
            } ?: throw PatchException("offline region expiration field read not found")
            (insns[expiryReadIdx] as ReferenceInstruction).reference as FieldReference
        }

        var hookedSites = 0
        classDefForEach { cls ->
            if (cls.type.startsWith("Lorg/ungoogled/")) return@classDefForEach
            val hasRead = cls.methods.any { m ->
                m.implementation?.instructions?.any { insn ->
                    insn.opcode == Opcode.IGET_WIDE &&
                        ((insn as? ReferenceInstruction)?.reference as? FieldReference)?.let {
                            it.definingClass == expiryField.definingClass &&
                                it.name == expiryField.name &&
                                it.type == "J"
                        } == true
                } == true
            }
            if (!hasRead) return@classDefForEach

            val mutableCls = mutableClassDefBy(cls.type)
            for (method in mutableCls.methods) {
                val insns = method.implementation?.instructions ?: continue
                val readIndices = insns.indices.filter { idx ->
                    val insn = insns[idx]
                    insn.opcode == Opcode.IGET_WIDE &&
                        ((insn as? ReferenceInstruction)?.reference as? FieldReference)?.let {
                            it.definingClass == expiryField.definingClass &&
                                it.name == expiryField.name &&
                                it.type == "J"
                        } == true
                }
                if (readIndices.isEmpty()) continue

                for (idx in readIndices.asReversed()) {
                    val reg = (insns[idx] as TwoRegisterInstruction).registerA
                    val invoke = if (reg <= 14) {
                        "invoke-static { v$reg, v${reg + 1} }, $OFFLINE_EXPIRY->extendTimestamp(J)J"
                    } else {
                        "invoke-static/range { v$reg .. v${reg + 1} }, $OFFLINE_EXPIRY->extendTimestamp(J)J"
                    }
                    method.addInstructions(
                        idx + 1,
                        """
                            $invoke
                            move-result-wide v$reg
                        """,
                    )
                    hookedSites++
                }
            }
        }

        if (hookedSites == 0) {
            throw PatchException("failed to hook any reads of ${expiryField.definingClass}->${expiryField.name}")
        }
    }
}
