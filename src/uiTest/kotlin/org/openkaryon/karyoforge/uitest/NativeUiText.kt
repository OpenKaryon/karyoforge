package org.openkaryon.karyoforge.uitest

import com.intellij.driver.client.Remote
import com.intellij.driver.model.OnDispatcher
import com.intellij.driver.sdk.ui.components.UiComponent

@Remote("javax.swing.text.JTextComponent")
interface NativeTextComponent {
    fun getText(): String?
}

/** One EDT call reads the displayed widget without racing document length against later text. */
fun UiComponent.nativeDocumentText(): String = driver.withContext(OnDispatcher.EDT) {
    driver.cast(component, NativeTextComponent::class).getText().orEmpty()
}
