package com.example

import com.example.notifications.DailyQuizScheduler
import java.util.Calendar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DailyQuizSchedulerTest {

  @Test
  fun computeNextTriggerMillis_schedulesSameDayWhenTargetTimeIsInFuture() {
    val now =
      Calendar.getInstance().apply {
        set(2026, Calendar.DECEMBER, 13, 8, 30, 0)
        set(Calendar.MILLISECOND, 0)
      }
    val nextMillis = DailyQuizScheduler.computeNextTriggerMillis(9, 0, now.timeInMillis)
    val result = Calendar.getInstance().apply { timeInMillis = nextMillis }

    assertEquals(2026, result.get(Calendar.YEAR))
    assertEquals(Calendar.DECEMBER, result.get(Calendar.MONTH))
    assertEquals(13, result.get(Calendar.DAY_OF_MONTH))
    assertEquals(9, result.get(Calendar.HOUR_OF_DAY))
    assertEquals(0, result.get(Calendar.MINUTE))
    assertEquals(0, result.get(Calendar.SECOND))
    assertTrue(nextMillis > now.timeInMillis)
  }

  @Test
  fun computeNextTriggerMillis_schedulesNextDayWhenTargetTimeAlreadyPassed() {
    val now =
      Calendar.getInstance().apply {
        set(2026, Calendar.DECEMBER, 13, 9, 15, 0)
        set(Calendar.MILLISECOND, 0)
      }
    val nextMillis = DailyQuizScheduler.computeNextTriggerMillis(9, 0, now.timeInMillis)
    val result = Calendar.getInstance().apply { timeInMillis = nextMillis }

    assertEquals(2026, result.get(Calendar.YEAR))
    assertEquals(Calendar.DECEMBER, result.get(Calendar.MONTH))
    assertEquals(14, result.get(Calendar.DAY_OF_MONTH))
    assertEquals(9, result.get(Calendar.HOUR_OF_DAY))
    assertEquals(0, result.get(Calendar.MINUTE))
  }

  @Test
  fun computeNextTriggerMillis_schedulesNextDayWhenExactSameTimestamp() {
    val now =
      Calendar.getInstance().apply {
        set(2026, Calendar.DECEMBER, 13, 9, 0, 0)
        set(Calendar.MILLISECOND, 0)
      }
    val nextMillis = DailyQuizScheduler.computeNextTriggerMillis(9, 0, now.timeInMillis)
    val result = Calendar.getInstance().apply { timeInMillis = nextMillis }

    assertEquals(14, result.get(Calendar.DAY_OF_MONTH))
  }
}
