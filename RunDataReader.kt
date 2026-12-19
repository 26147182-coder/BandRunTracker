package com.anatus.bandruntracker

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import java.time.Duration
import java.time.Instant

data class RunSummary(
    val warmupMinutes: Double,
    val runMinutes: Double,
    val totalSteps: Long,
    val distanceKm: Double,
    val cadenceSpm: Double,
    val paceMinPerKm: Double,
    val avgHr: Long?,
    val maxHr: Long?
)

class RunDataReader(private val context: Context) {
    val client: HealthConnectClient by lazy { HealthConnectClient.getOrCreate(context) }

    val permissions = setOf(
        HealthPermission.getReadPermission(StepsRecord::class),
        HealthPermission.getReadPermission(DistanceRecord::class),
        HealthPermission.getReadPermission(HeartRateRecord::class)
    )

    suspend fun getRunSummary(startTime: Instant, endTime: Instant): RunSummary {
        // 1. Đọc chi tiết bước chân để tìm mốc kết thúc đi bộ khởi động (cadence < 130 spm)
        val stepRecords = client.readRecords(
            ReadRecordsRequest(
                recordType = StepsRecord::class,
                timeRangeFilter = TimeRangeFilter.between(startTime, endTime)
            )
        ).records.sortedBy { it.startTime }

        var mainRunStart = startTime
        for (record in stepRecords) {
            val mins = Duration.between(record.startTime, record.endTime).seconds / 60.0
            if (mins > 0) {
                val spm = record.count / mins
                if (spm >= 145.0) { // Ngưỡng bắt đầu chạy chính
                    mainRunStart = record.startTime
                    break
                }
            }
        }

        val warmupMinutes = Duration.between(startTime, mainRunStart).seconds / 60.0
        val effectiveStart = if (mainRunStart.isBefore(endTime)) mainRunStart else startTime

        // 2. Tổng hợp chỉ số cho phần Chạy chính
        val response = client.aggregate(
            AggregateRequest(
                metrics = setOf(
                    StepsRecord.COUNT_TOTAL,
                    DistanceRecord.DISTANCE_TOTAL,
                    HeartRateRecord.BPM_AVG,
                    HeartRateRecord.BPM_MAX
                ),
                timeRangeFilter = TimeRangeFilter.between(effectiveStart, endTime)
            )
        )

        val steps = response[StepsRecord.COUNT_TOTAL] ?: 0L
        val distanceKm = (response[DistanceRecord.DISTANCE_TOTAL]?.inMeters ?: 0.0) / 1000.0
        val runMinutes = (Duration.between(effectiveStart, endTime).seconds / 60.0).coerceAtLeast(0.01)
        val cadence = steps / runMinutes
        val pace = if (distanceKm > 0) runMinutes / distanceKm else 0.0

        return RunSummary(
            warmupMinutes = warmupMinutes,
            runMinutes = runMinutes,
            totalSteps = steps,
            distanceKm = distanceKm,
            cadenceSpm = cadence,
            paceMinPerKm = pace,
            avgHr = response[HeartRateRecord.BPM_AVG],
            maxHr = response[HeartRateRecord.BPM_MAX]
        )
    }
}
