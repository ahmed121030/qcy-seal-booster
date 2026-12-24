package com.ahmed.qcysealbooster.ui

import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.sin

/**
 * Shared multi-core CPU worker pool distributing Liquid Glass backdrop physics, particle math,
 * offscreen overlay synthesis, and dial spectrum calculations across all available CPU cores
 * while keeping Core #0 (Main UI Thread) + Android RenderThread/GPU focused on compositing & AGSL shaders.
 */
object ParallelGlassCoordinator {

    val cpuCoreCount: Int = Runtime.getRuntime().availableProcessors().coerceIn(2, 8)
    private val workerCount: Int = (cpuCoreCount - 1).coerceIn(2, 7)

    private val threadSeq = AtomicInteger(1)

    val workerPool: ExecutorService = Executors.newFixedThreadPool(workerCount) { runnable ->
        Thread(runnable, "LiquidGlass-Core-${threadSeq.getAndIncrement()}").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY + 1
        }
    }

    /**
     * Splits an indexed workload [0 until count) evenly across CPU worker cores in parallel
     * and joins cleanly before returning on the calling background frame builder.
     */
    fun parallelRange(count: Int, task: (index: Int) -> Unit) {
        if (count <= 0) return
        val slices = minOf(workerCount, count)
        if (slices <= 1) {
            for (i in 0 until count) task(i)
            return
        }
        val chunk = (count + slices - 1) / slices
        val latch = CountDownLatch(slices)
        for (s in 0 until slices) {
            val start = s * chunk
            val end = minOf(start + chunk, count)
            workerPool.execute {
                try {
                    for (i in start until end) task(i)
                } finally {
                    latch.countDown()
                }
            }
        }
        latch.await()
    }

    /**
     * Submits a background compute task only when no prior run for [inFlight] is active.
     */
    fun submitIfIdle(inFlight: AtomicBoolean, block: () -> Unit) {
        if (!inFlight.compareAndSet(false, true)) return
        workerPool.execute {
            try {
                block()
            } finally {
                inFlight.set(false)
            }
        }
    }

    /**
     * Computes sine wave Y samples off Core #0 into [outY].
     */
    fun computeSineWaveY(
        pointCount: Int,
        stepX: Float,
        baseY: Float,
        amp: Float,
        freq: Float,
        phase: Float,
        outY: FloatArray
    ) {
        val safeCount = minOf(pointCount, outY.size)
        for (i in 0 until safeCount) {
            outY[i] = baseY + sin(i * stepX * freq + phase) * amp
        }
    }
}
