package eu.frigo.farmafacile.presentation.screens.dosage

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import eu.frigo.farmafacile.core.utils.DosageScheduleCalculator
import eu.frigo.farmafacile.core.utils.DoseScheduleKeyFormatter
import eu.frigo.farmafacile.domain.model.DosageScheduleMode
import eu.frigo.farmafacile.domain.model.DoseStatus
import eu.frigo.farmafacile.domain.model.IntervalAnchorMode
import eu.frigo.farmafacile.domain.model.UserMedicine
import eu.frigo.farmafacile.domain.repository.DoseLogRepository
import eu.frigo.farmafacile.domain.repository.UserMedicineRepository
import eu.frigo.farmafacile.domain.scheduler.ReminderScheduler
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import javax.inject.Inject

data class ScheduledDoseItem(
    val medicine: UserMedicine,
    val time: String,
    val scheduledDateTime: String,
    val status: DoseStatus,
    val actionTime: Long? = null
)

data class DosageUiState(
    val currentDate: LocalDate = LocalDate.now(),
    val scheduledDoses: List<ScheduledDoseItem> = emptyList(),
    val takenCount: Int = 0,
    val totalCount: Int = 0,
    val isLoading: Boolean = false
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class DosageViewModel @Inject constructor(
    private val userMedicineRepository: UserMedicineRepository,
    private val doseLogRepository: DoseLogRepository,
    private val reminderScheduler: ReminderScheduler,
    private val clock: Clock
) : ViewModel() {

    private val timeFormatter = DateTimeFormatter.ofPattern("HH:mm")
    private val _currentDate = MutableStateFlow(LocalDate.now(clock))

    val uiState: StateFlow<DosageUiState> = _currentDate.flatMapLatest { date ->
        combine(
            userMedicineRepository.getAllActiveMedicines(),
            doseLogRepository.getLogsForDate(date.toString())
        ) { medicines, todayLogs ->
            val logsMap = todayLogs.associateBy {
                "${it.medicineId}_${DoseScheduleKeyFormatter.normalize(it.scheduledTime)}"
            }

            val scheduledItems = mutableListOf<ScheduledDoseItem>()

            for (med in medicines) {
                if (med.quantity <= 0) continue
                val schedule = med.dosageSchedule ?: continue
                if (!schedule.isActive) continue

                val lastTakenAt = if (
                    schedule.effectiveMode == DosageScheduleMode.EVERY_N_HOURS &&
                    schedule.effectiveIntervalAnchorMode == IntervalAnchorMode.FROM_LAST_INTAKE
                ) {
                    doseLogRepository.getLatestTakenTimestamp(med.id)?.let { Instant.ofEpochMilli(it) }
                } else {
                    null
                }

                val doseDateTimes = DosageScheduleCalculator.computeDosesForDate(
                    schedule = schedule,
                    date = date,
                    zone = clock.zone,
                    lastTakenAt = lastTakenAt
                )

                for (dt in doseDateTimes) {
                    val timeLabel = dt.toLocalTime().format(timeFormatter)
                    val fullScheduled = DoseScheduleKeyFormatter.format(dt)
                    val key = "${med.id}_$fullScheduled"
                    val log = logsMap[key]

                    scheduledItems.add(
                        ScheduledDoseItem(
                            medicine = med,
                            time = timeLabel,
                            scheduledDateTime = fullScheduled,
                            status = log?.status ?: DoseStatus.PENDING,
                            actionTime = log?.actionTime
                        )
                    )
                }
            }

            scheduledItems.sortBy { it.time }

            val taken = scheduledItems.count { it.status == DoseStatus.TAKEN }

            DosageUiState(
                currentDate = date,
                scheduledDoses = scheduledItems,
                takenCount = taken,
                totalCount = scheduledItems.size
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), DosageUiState(currentDate = LocalDate.now(clock)))

    fun refreshDate() {
        val today = LocalDate.now(clock)
        if (_currentDate.value != today) {
            _currentDate.value = today
        }
    }

    fun markDose(item: ScheduledDoseItem, status: DoseStatus) {
        viewModelScope.launch {
            doseLogRepository.logDose(
                medicineId = item.medicine.id,
                medicineName = item.medicine.name,
                scheduledTime = item.scheduledDateTime,
                status = status
            )

            if (status == DoseStatus.TAKEN &&
                item.medicine.dosageSchedule?.decrementQuantityOnTake == true &&
                item.medicine.quantity > 0
            ) {
                val fresh = userMedicineRepository.getMedicineById(item.medicine.id) ?: item.medicine
                if (fresh.quantity > 0) {
                    userMedicineRepository.insertOrUpdateMedicine(
                        fresh.copy(
                            quantity = (fresh.quantity - 1).coerceAtLeast(0),
                            updatedAt = clock.millis()
                        )
                    )
                }
            }

            reminderScheduler.syncMedicineReminders(item.medicine.id)
        }
    }
}
