package eu.frigo.farmafacile.screenshots

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import eu.frigo.farmafacile.core.utils.ExpiryUrgencyCalculator
import eu.frigo.farmafacile.domain.model.DosageSchedule
import eu.frigo.farmafacile.domain.model.DoseStatus
import eu.frigo.farmafacile.domain.model.MedicineList
import eu.frigo.farmafacile.domain.model.ThemeMode
import eu.frigo.farmafacile.domain.model.UserMedicine
import eu.frigo.farmafacile.presentation.screens.detail.ListDetailScreen
import eu.frigo.farmafacile.presentation.screens.detail.ListDetailUiState
import eu.frigo.farmafacile.presentation.screens.detail.ListDetailViewModel
import eu.frigo.farmafacile.presentation.screens.detail.MedicineItemUi
import eu.frigo.farmafacile.presentation.screens.dosage.DosageScreen
import eu.frigo.farmafacile.presentation.screens.dosage.DosageUiState
import eu.frigo.farmafacile.presentation.screens.dosage.DosageViewModel
import eu.frigo.farmafacile.presentation.screens.dosage.ScheduledDoseItem
import eu.frigo.farmafacile.presentation.screens.lists.ListWithStats
import eu.frigo.farmafacile.presentation.screens.lists.ListsScreen
import eu.frigo.farmafacile.presentation.screens.lists.ListsUiState
import eu.frigo.farmafacile.presentation.screens.lists.ListsViewModel
import eu.frigo.farmafacile.presentation.screens.settings.SettingsScreen
import eu.frigo.farmafacile.presentation.screens.settings.SettingsUiState
import eu.frigo.farmafacile.presentation.screens.settings.SettingsViewModel
import eu.frigo.farmafacile.presentation.theme.FarmaFacileTheme
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import java.time.Instant
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
class FastlaneScreenshotsTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val outputDir = File("../fastlane/metadata/android/it-IT/images/phoneScreenshots").apply {
        mkdirs()
    }

    private val today = LocalDate.of(2026, 12, 31)

    private fun saveScreenshot(fileName: String) {
        composeRule.waitForIdle()
        var bitmap: Bitmap? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val view = composeRule.activity.window.decorView
            val width = view.width.takeIf { it > 0 } ?: 1080
            val height = view.height.takeIf { it > 0 } ?: 2340
            if (view.width == 0 || view.height == 0) {
                view.measure(
                    View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
                )
                view.layout(0, 0, width, height)
            }
            val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            view.draw(canvas)
            bitmap = bmp
        }
        val file = File(outputDir, fileName)
        FileOutputStream(file).use { out ->
            checkNotNull(bitmap).compress(Bitmap.CompressFormat.PNG, 100, out)
        }
    }

    private fun listsViewModel(): ListsViewModel {
        val home = MedicineList(id = "home", name = "Casa", description = "Armadietto principale")
        val travel = MedicineList(id = "travel", name = "Viaggio", description = "Kit pronto soccorso")
        val office = MedicineList(id = "office", name = "Studio", description = "Cassetto scrivania")
        return mockk<ListsViewModel>(relaxed = true).apply {
            every { uiState } returns MutableStateFlow(
                ListsUiState(
                    isLoading = false,
                    defaultListId = "home",
                    lists = listOf(
                        ListWithStats(home, totalCount = 12, expiredCount = 1, criticalCount = 2),
                        ListWithStats(travel, totalCount = 5, expiredCount = 0, criticalCount = 1),
                        ListWithStats(office, totalCount = 3, expiredCount = 0, criticalCount = 0)
                    ),
                    catalogTotalCount = 148200,
                    devicesTotalCount = 1690400
                )
            )
        }
    }

    private fun listDetailViewModel(): ListDetailViewModel {
        val home = MedicineList(id = "home", name = "Casa", description = "Armadietto principale")
        val meds = listOf(
            UserMedicine(
                id = "m1",
                listId = "home",
                name = "Tachipirina 1000 mg",
                activeIngredient = "Paracetamolo",
                aic = "012745144",
                expiryDate = today.plusMonths(10),
                lotNumber = "L2614A",
                quantity = 2,
                dosageSchedule = DosageSchedule(times = listOf("08:00", "20:00"), instructions = "1 compressa")
            ),
            UserMedicine(
                id = "m2",
                listId = "home",
                name = "Brufen 400 mg",
                activeIngredient = "Ibuprofene",
                aic = "022593152",
                expiryDate = today.plusDays(18),
                lotNumber = "K9032B",
                quantity = 1
            ),
            UserMedicine(
                id = "m3",
                listId = "home",
                name = "Collirio Idratante",
                activeIngredient = "Acido ialuronico",
                expiryDate = today.plusMonths(6),
                openedDate = today.minusDays(20),
                paoDays = 30,
                quantity = 1
            ),
            UserMedicine(
                id = "m4",
                listId = "home",
                name = "Garze Sterili 10x10",
                activeIngredient = "Dispositivo medico",
                expiryDate = today.minusDays(5),
                quantity = 1
            )
        ).map { med ->
            MedicineItemUi(
                medicine = med,
                expiryStatus = ExpiryUrgencyCalculator.calculate(med.expiryDate, today)
            )
        }

        return mockk<ListDetailViewModel>(relaxed = true).apply {
            every { listId } returns "home"
            every { uiState } returns MutableStateFlow(
                ListDetailUiState(
                    list = home,
                    medicines = meds,
                    filteredMedicines = meds,
                    isLoading = false
                )
            )
        }
    }

    private fun dosageViewModel(): DosageViewModel {
        val m1 = UserMedicine(
            id = "m1",
            listId = "home",
            name = "Tachipirina 1000 mg",
            activeIngredient = "Paracetamolo",
            dosageSchedule = DosageSchedule(times = listOf("08:00", "20:00"), instructions = "Dopo i pasti")
        )
        val m2 = UserMedicine(
            id = "m2",
            listId = "home",
            name = "Vitamina D3",
            activeIngredient = "Colecalciferolo",
            dosageSchedule = DosageSchedule(times = listOf("09:00"), instructions = "1 compressa")
        )
        val m3 = UserMedicine(
            id = "m3",
            listId = "home",
            name = "Collirio Idratante",
            activeIngredient = "Acido ialuronico",
            dosageSchedule = DosageSchedule(times = listOf("14:00"), instructions = "2 gocce per occhio")
        )

        return mockk<DosageViewModel>(relaxed = true).apply {
            every { uiState } returns MutableStateFlow(
                DosageUiState(
                    currentDate = today,
                    scheduledDoses = listOf(
                        ScheduledDoseItem(m1, "08:00", "${today}T08:00", DoseStatus.TAKEN, actionTime = System.currentTimeMillis()),
                        ScheduledDoseItem(m2, "09:00", "${today}T09:00", DoseStatus.TAKEN, actionTime = System.currentTimeMillis()),
                        ScheduledDoseItem(m3, "14:00", "${today}T14:00", DoseStatus.PENDING),
                        ScheduledDoseItem(m1, "20:00", "${today}T20:00", DoseStatus.PENDING)
                    ),
                    takenCount = 2,
                    totalCount = 4,
                    isLoading = false
                )
            )
        }
    }

    private fun settingsViewModel(darkTheme: Boolean): SettingsViewModel {
        val syncTs = Instant.parse("2026-12-28T09:30:00Z").toEpochMilli()
        return mockk<SettingsViewModel>(relaxed = true).apply {
            every { uiState } returns MutableStateFlow(
                SettingsUiState(
                    lastUpdatedTimestamp = syncTs,
                    aifaCatalogVersion = "2026.12",
                    totalCatalogCount = 148200,
                    devicesLastUpdatedTimestamp = syncTs,
                    devicesCatalogVersion = "2026.12",
                    totalDevicesCount = 1690400,
                    isCatalogAutoSyncEnabled = false,
                    themeMode = if (darkTheme) ThemeMode.DARK else ThemeMode.LIGHT,
                    dynamicColorEnabled = false,
                    expiryReminderDays = 30,
                    paoRecalculationEnabled = true,
                    defaultPaoDays = 30
                )
            )
        }
    }

    @Test
    fun captureListsLight() {
        val vm = listsViewModel()
        composeRule.setContent {
            FarmaFacileTheme(darkTheme = false, dynamicColor = false) {
                ListsScreen(vm, {}, {}, {})
            }
        }
        saveScreenshot("1_lists_light.png")
    }

    @Test
    fun captureListDetailLight() {
        val vm = listDetailViewModel()
        composeRule.setContent {
            FarmaFacileTheme(darkTheme = false, dynamicColor = false) {
                ListDetailScreen(vm, {}, {}, {}, { _, _ -> })
            }
        }
        saveScreenshot("2_list_detail_light.png")
    }

    @Test
    fun captureDosageLight() {
        val vm = dosageViewModel()
        composeRule.setContent {
            FarmaFacileTheme(darkTheme = false, dynamicColor = false) {
                DosageScreen(vm, {})
            }
        }
        saveScreenshot("3_dosage_light.png")
    }

    @Test
    fun captureSettingsLight() {
        val vm = settingsViewModel(darkTheme = false)
        composeRule.setContent {
            FarmaFacileTheme(darkTheme = false, dynamicColor = false) {
                SettingsScreen(vm, {})
            }
        }
        saveScreenshot("4_settings_light.png")
    }

    @Test
    fun captureListsDark() {
        val vm = listsViewModel()
        composeRule.setContent {
            FarmaFacileTheme(darkTheme = true, dynamicColor = false) {
                ListsScreen(vm, {}, {}, {})
            }
        }
        saveScreenshot("5_lists_dark.png")
    }

    @Test
    fun captureListDetailDark() {
        val vm = listDetailViewModel()
        composeRule.setContent {
            FarmaFacileTheme(darkTheme = true, dynamicColor = false) {
                ListDetailScreen(vm, {}, {}, {}, { _, _ -> })
            }
        }
        saveScreenshot("6_list_detail_dark.png")
    }

    @Test
    fun captureDosageDark() {
        val vm = dosageViewModel()
        composeRule.setContent {
            FarmaFacileTheme(darkTheme = true, dynamicColor = false) {
                DosageScreen(vm, {})
            }
        }
        saveScreenshot("7_dosage_dark.png")
    }

    @Test
    fun captureSettingsDark() {
        val vm = settingsViewModel(darkTheme = true)
        composeRule.setContent {
            FarmaFacileTheme(darkTheme = true, dynamicColor = false) {
                SettingsScreen(vm, {})
            }
        }
        saveScreenshot("8_settings_dark.png")
    }
}
