/*  Copyright (C) 2026 Gadgetbridge contributors

    This file is part of Gadgetbridge.

    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published
    by the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Gadgetbridge is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.externalevents.notifications

import androidx.annotation.VisibleForTesting

/**
 * The phone notifications Gadgetbridge knows of, by their Android key
 * (`StatusBarNotification.getKey()`), and the id each forwarded one was handed to the devices
 * under.
 *
 * An update of a forwarded notification is forwarded under the same id, so devices can update it
 * in place, and its removal deletes exactly that id. Entries are only dropped when their
 * notification is removed, so there is no limit to outgrow.
 *
 * A notification is either known (it was active when the listener connected, and not forwarded
 * since) or forwarded. Both remember a fingerprint of the content last seen or sent, so a re-post
 * with unchanged content is not forwarded again.
 *
 * One instance per process ([INSTANCE]), so it outlives the listener being rebound. Not persisted:
 * after a restart of the app, the notifications forwarded before are unknown.
 */
class NotificationTracker {
    private sealed class Entry {
        abstract val fingerprint: Int
    }

    private data class Known(override val fingerprint: Int) : Entry()

    private data class Forwarded(
        val id: Int,
        val packageName: String,
        override val fingerprint: Int,
    ) : Entry()

    private val entries = HashMap<String, Entry>()
    private val keysById = HashMap<Int, String>()

    /**
     * The package of each forwarded id, also after its notification was removed, as a device may
     * still show it, e.g. while its deletion is deferred, and the user may mute the app from there
     */
    private val packagesById = object : LinkedHashMap<Int, String>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, String>?): Boolean =
            size > PACKAGE_HISTORY
    }

    /**
     * @return the id the notification was forwarded under, `null` if it was not forwarded
     */
    @Synchronized
    fun idFor(key: String): Int? = (entries[key] as? Forwarded)?.id

    /**
     * @return whether the notification is known or was forwarded with the same content, the
     * content last sent for a forwarded one
     */
    @Synchronized
    fun isUnchanged(key: String, fingerprint: Int): Boolean = entries[key]?.fingerprint == fingerprint

    @Synchronized
    fun onForwarded(key: String, id: Int, packageName: String, fingerprint: Int) {
        val previous = entries[key]
        if (previous is Forwarded && previous.id != id) {
            keysById.remove(previous.id)
        }
        entries[key] = Forwarded(id, packageName, fingerprint)
        keysById[id] = key
        packagesById.remove(id)
        packagesById[id] = packageName
    }

    /**
     * Remembers an active notification that is not forwarded, e.g. one that was already there
     * when the listener connected, so a re-post of it with unchanged content is not forwarded as
     * a new one. Does nothing for a forwarded notification, whose deletion must not get lost.
     */
    @Synchronized
    fun markKnown(key: String, fingerprint: Int) {
        if (entries[key] !is Forwarded) {
            entries[key] = Known(fingerprint)
        }
    }

    /**
     * Forgets the notification.
     *
     * @return the id it was forwarded under, to delete from the devices; `null` if it was not
     * forwarded
     */
    @Synchronized
    fun onRemoved(key: String): Int? {
        val entry = entries.remove(key) as? Forwarded ?: return null
        keysById.remove(entry.id)
        return entry.id
    }

    /**
     * Forgets every notification that is not active anymore, as its removal was missed.
     *
     * @return the ids of the forwarded ones among them, to delete from the devices
     */
    @Synchronized
    fun reconcile(activeKeys: Set<String>): List<Int> {
        val removedIds = ArrayList<Int>()
        val iterator = entries.entries.iterator()
        while (iterator.hasNext()) {
            val (key, entry) = iterator.next()
            if (key in activeKeys) {
                continue
            }
            iterator.remove()
            if (entry is Forwarded) {
                keysById.remove(entry.id)
                removedIds.add(entry.id)
            }
        }
        return removedIds
    }

    /**
     * @return the key of the active notification forwarded under the id, `null` if there is none
     */
    @Synchronized
    fun keyFor(id: Int): String? = keysById[id]

    /**
     * @return the package of the notification forwarded under the id, also if it was removed
     * since, as long as not too many others were forwarded after it
     */
    @Synchronized
    fun packageFor(id: Int): String? = packagesById[id]

    /**
     * @return the ids of the forwarded notifications that are active
     */
    @Synchronized
    fun forwardedIds(): Set<Int> = HashSet(keysById.keys)

    @Synchronized
    fun isEmpty(): Boolean = entries.isEmpty()

    @VisibleForTesting
    @Synchronized
    fun reset() {
        entries.clear()
        keysById.clear()
        packagesById.clear()
    }

    companion object {
        @VisibleForTesting
        const val PACKAGE_HISTORY = 64

        @JvmField
        val INSTANCE = NotificationTracker()
    }
}
