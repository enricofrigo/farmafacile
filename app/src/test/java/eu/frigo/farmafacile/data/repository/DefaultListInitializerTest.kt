package eu.frigo.farmafacile.data.repository

import eu.frigo.farmafacile.domain.model.MedicineList
import eu.frigo.farmafacile.domain.repository.MedicineListRepository
import eu.frigo.farmafacile.domain.repository.SettingsRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DefaultListInitializerTest {

    private lateinit var listRepository: MedicineListRepository
    private lateinit var settingsRepository: SettingsRepository

    private val listsFlow = MutableStateFlow<List<MedicineList>>(emptyList())
    private val initializedFlow = MutableStateFlow(false)
    private val defaultListIdFlow = MutableStateFlow<String?>(null)

    @Before
    fun setup() {
        listRepository = mockk(relaxed = true)
        settingsRepository = mockk(relaxed = true)

        every { listRepository.getAllLists() } returns listsFlow
        coEvery { listRepository.insertOrUpdateList(any()) } answers {
            val inserted = firstArg<MedicineList>()
            listsFlow.value = listsFlow.value.filterNot { it.id == inserted.id } + inserted
        }
        coEvery { listRepository.getListById(any()) } answers {
            val id = firstArg<String>()
            listsFlow.value.firstOrNull { it.id == id }
        }

        every { settingsRepository.hasInitializedDefaultList() } returns initializedFlow
        coEvery { settingsRepository.setDefaultListInitialized(any()) } answers {
            initializedFlow.value = firstArg()
        }
        every { settingsRepository.getDefaultListId() } returns defaultListIdFlow
        coEvery { settingsRepository.setDefaultListId(any()) } answers {
            defaultListIdFlow.value = firstArg()
        }
    }

    @Test
    fun `first launch creates Casa list, marks it default, and returns its id for direct navigation`() = runTest {
        val initializer = DefaultListInitializer(listRepository, settingsRepository)

        val resolvedId = initializer.ensureInitializedAndResolveDefaultListId()

        assertNotNull(resolvedId)
        assertEquals(1, listsFlow.value.size)
        assertEquals("Casa", listsFlow.value.first().name)
        assertEquals(listsFlow.value.first().id, resolvedId)
        assertEquals(resolvedId, defaultListIdFlow.value)
        assertTrue(initializedFlow.value)
    }

    @Test
    fun `subsequent launch respects user unsetting the default list`() = runTest {
        val existing = MedicineList(id = "home", name = "Casa")
        listsFlow.value = listOf(existing)
        initializedFlow.value = true
        defaultListIdFlow.value = null

        val initializer = DefaultListInitializer(listRepository, settingsRepository)
        val resolvedId = initializer.ensureInitializedAndResolveDefaultListId()

        assertNull(resolvedId)
        coVerify(exactly = 0) { settingsRepository.setDefaultListId(any()) }
    }
}
