package org.openkaryon.karyoforge.uitest

import com.intellij.driver.client.Driver
import com.intellij.driver.sdk.invokeAction
import com.intellij.driver.sdk.ui.components.elements.accessibleTree
import com.intellij.driver.sdk.ui.components.elements.dialog
import com.intellij.driver.sdk.ui.components.elements.textField
import com.intellij.driver.sdk.ui.ui

fun Driver.runLocalScriptFromSettings(type: String, fieldPrefix: String, command: String, script: String, arguments: String) {
    invokeAction("editRunConfigurations", now = false)
    ui.dialog({ byTitle("Run/Debug Configurations") }) {
        x { byAccessibleName("Add New Configuration") }.click()
        ui.accessibleTree { byClass("MyTree") }.clickPath(type)

        textField { byAttribute("name", "${fieldPrefix}Command") }.text = command
        textField { byAttribute("name", "${fieldPrefix}Script") }.text = script
        textField { byAttribute("name", "${fieldPrefix}Arguments") }.text = arguments
        x { and(byClass("MainButton"), byAccessibleName("Run")) }.click()
    }
}
