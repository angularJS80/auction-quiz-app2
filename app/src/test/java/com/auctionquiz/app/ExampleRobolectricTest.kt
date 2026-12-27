package com.auctionquiz.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @Test
  fun `app name matches 365 auction quiz label`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertEquals("365경매퀴즈", appName)
  }

  @Test
  fun `work database impl and input mergers are instantiable`() {
    val implClass = Class.forName("androidx.work.impl.WorkDatabase_Impl")
    assertNotNull(implClass.getDeclaredConstructor().newInstance())

    val overwritingMerger = Class.forName("androidx.work.OverwritingInputMerger")
    assertNotNull(overwritingMerger.getDeclaredConstructor().newInstance())

    val arrayMerger = Class.forName("androidx.work.ArrayCreatingInputMerger")
    assertNotNull(arrayMerger.getDeclaredConstructor().newInstance())
  }

  @Test
  fun `work manager initializer initializes without crashing`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val initializerClass = Class.forName("androidx.work.WorkManagerInitializer")
    val initializer = initializerClass.getDeclaredConstructor().newInstance()
    val createMethod = initializerClass.getMethod("create", Context::class.java)
    assertNotNull(createMethod.invoke(initializer, context))
  }
}
