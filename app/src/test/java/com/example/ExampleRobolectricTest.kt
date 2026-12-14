package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.notifications.DailyQuizScheduler
import java.util.Calendar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @Test
  fun `app name matches Korean auction quiz label`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertEquals("경매 퀴즈", appName)
  }

  @Test
  fun `computeNextTriggerMillis schedules same day when target time is in future`() {
    val now =
      Calendar.getInstance().apply {
        set(2026, Calendar.DECEMBER, 13, 8, 30, 0)
        set(Calendar.MILLISECOND, 0)
      }
    val nextMillis = DailyQuizScheduler.computeNextTriggerMillis(9, 0, now.timeInMillis)
    val result = Calendar.getInstance().apply { timeInMillis = nextMillis }

    assertEquals(13, result.get(Calendar.DAY_OF_MONTH))
    assertEquals(9, result.get(Calendar.HOUR_OF_DAY))
    assertEquals(0, result.get(Calendar.MINUTE))
    assertTrue(nextMillis > now.timeInMillis)
  }

  @Test
  fun `computeNextTriggerMillis schedules next day when target time already passed`() {
    val now =
      Calendar.getInstance().apply {
        set(2026, Calendar.DECEMBER, 13, 9, 15, 0)
        set(Calendar.MILLISECOND, 0)
      }
    val nextMillis = DailyQuizScheduler.computeNextTriggerMillis(9, 0, now.timeInMillis)
    val result = Calendar.getInstance().apply { timeInMillis = nextMillis }

    assertEquals(14, result.get(Calendar.DAY_OF_MONTH))
    assertEquals(9, result.get(Calendar.HOUR_OF_DAY))
    assertEquals(0, result.get(Calendar.MINUTE))
  }
}
