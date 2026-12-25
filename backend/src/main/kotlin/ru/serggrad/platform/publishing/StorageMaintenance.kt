package ru.serggrad.platform.publishing

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.slf4j.LoggerFactory

fun startStorageMaintenance(service: PublishingService): Job = CoroutineScope(Dispatchers.IO).launch {
    val logger = LoggerFactory.getLogger("StorageMaintenance")
    while (isActive) {
        try {
            service.cleanup()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            logger.warn("Storage maintenance failed; retrying in one minute", failure)
        }
        delay(60_000)
    }
}
