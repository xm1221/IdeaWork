package cn.xm1221.ideawork.dimension.acl

import cn.xm1221.ideawork.api.dimension.AccessMode
import cn.xm1221.ideawork.dimension.model.DimensionRecord
import java.util.UUID

/** Outcome of an ACL mutation. Both [APPLIED] and [UNCHANGED] leave the record valid. */
enum class AclResult {
    APPLIED,
    UNCHANGED,
    REJECTED_PRIVATE_REQUIRES_OWNER,
    ;

    val isSuccess: Boolean
        get() = this != REJECTED_PRIVATE_REQUIRES_OWNER
}

/**
 * Pure, stateless access-control rules for dimension records.
 *
 * - A [AccessMode.PUBLIC] record can be entered by anyone.
 * - A [AccessMode.PRIVATE] record can be entered by its owner, a trusted player, or an operator.
 *
 * Mutations update only the supplied record in place; persisting it is the caller's job. The
 * trusted set is kept when switching between public and private and may be pre-populated while a
 * record is public. The owner is allowed implicitly and needs no trusted entry.
 */
object DimensionAclService {
    @JvmStatic
    fun canEnter(record: DimensionRecord, playerId: UUID, isOp: Boolean): Boolean =
        when (record.access) {
            AccessMode.PUBLIC -> true
            AccessMode.PRIVATE -> isOp || record.owner == playerId || record.trusted.contains(playerId)
        }

    /**
     * Switches [record] to [mode]. Refuses to make a record private when it has no owner, leaving
     * it unchanged. Trusted players are preserved across access-mode changes.
     */
    @JvmStatic
    fun setAccess(record: DimensionRecord, mode: AccessMode): AclResult {
        if (mode == AccessMode.PRIVATE && record.owner == null) {
            return AclResult.REJECTED_PRIVATE_REQUIRES_OWNER
        }
        if (record.access == mode) {
            return AclResult.UNCHANGED
        }
        record.access = mode
        return AclResult.APPLIED
    }

    /**
     * Adds or removes [targetId] from [record].trusted. The record owner may appear in the set,
     * but is always allowed independently of membership.
     */
    @JvmStatic
    fun setTrusted(record: DimensionRecord, targetId: UUID, trusted: Boolean): AclResult {
        val changed = if (trusted) {
            record.trusted.add(targetId)
        } else {
            record.trusted.remove(targetId)
        }
        return if (changed) AclResult.APPLIED else AclResult.UNCHANGED
    }
}
