package dev.clavent.health

/** One row of Health › Akış: a reading, an answered dose (at the answer's time) or a file entry. */
sealed interface FlowItem {
    val at: Long

    data class Reading(
        val m: Measurement,
    ) : FlowItem {
        override val at get() = m.takenAt
    }

    data class Dose(
        val log: DoseLog,
        val med: Med,
    ) : FlowItem {
        override val at get() = log.at
    }

    data class Entry(
        val e: HealthEntry,
    ) : FlowItem {
        override val at get() = e.at
    }

    companion object {
        /** Newest first; a dose whose medicine was deleted is left out. */
        fun merge(
            readings: List<Measurement>,
            doses: List<DoseLog>,
            meds: List<Med>,
            entries: List<HealthEntry>,
        ): List<FlowItem> {
            val byId = meds.associateBy { it.id }
            return (readings.map(::Reading) + doses.mapNotNull { d -> byId[d.medId]?.let { Dose(d, it) } } + entries.map(::Entry)).sortedByDescending { it.at }
        }
    }
}
