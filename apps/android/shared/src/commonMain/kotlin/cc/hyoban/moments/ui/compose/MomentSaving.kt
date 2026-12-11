package cc.hyoban.moments.ui.compose

/** What 保存 (or ⌘↩) does with what the page holds. */
internal enum class SaveTap {
    /** Nothing a Moment can be kept as: the words field says so. */
    EMPTY,

    /** A Moment being changed with nothing changed: the page closes. */
    LEAVE,
    SAVE,
}

/**
 * What 保存 does: with a Moment to write ([withMoment]) and nothing [written], nor kept by its
 * place alone ([keptAlone]), nor with a meal or a cost at a place ([spentAtPlace]), it is empty;
 * one being changed ([editing]) with nothing [changed] just closes; anything else is saved.
 */
internal fun saveTap(withMoment: Boolean, written: Boolean, keptAlone: Boolean, spentAtPlace: Boolean, editing: Boolean, changed: Boolean): SaveTap = when {
    withMoment && !written && !keptAlone && !spentAtPlace -> SaveTap.EMPTY
    editing && !changed -> SaveTap.LEAVE
    else -> SaveTap.SAVE
}

/**
 * Whether leaving loses something: for a new one, anything written in it or its parts; for one
 * being changed, any change to it ([momentChanged]) or to its place's kind ([kindChanged]).
 */
internal fun losesOnLeave(
    editing: Boolean,
    withMoment: Boolean,
    written: Boolean,
    partsHold: Boolean,
    partsWritten: Boolean,
    momentChanged: Boolean,
    kindChanged: Boolean,
): Boolean = if (!editing) (withMoment && (written || partsHold)) || partsWritten else momentChanged || kindChanged
