package me.zerot2.talaria

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.util.concurrent.Executors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout

/** Keep Main installed until every screen has stopped its requests and polling. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class TestViewModels {
    private val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val jobs = mutableListOf<Job>()

    fun setUp() = Dispatchers.setMain(main)

    fun <T : ViewModel> track(model: T): T {
        jobs += model.viewModelScope.coroutineContext.job
        return model
    }

    fun tearDown() {
        try {
            jobs.forEach { it.cancel() }
            runBlocking { withTimeout(5_000) { jobs.joinAll() } }
        } finally {
            Dispatchers.resetMain()
            main.close()
        }
    }
}
