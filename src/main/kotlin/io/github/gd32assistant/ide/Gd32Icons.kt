package io.github.gd32assistant.ide

import com.intellij.openapi.util.IconLoader
import javax.swing.Icon

/** Plugin-owned vector icons. Each has a light and a dark variant in the JAR. */
object Gd32Icons {
    val ProjectType: Icon = IconLoader.getIcon("/icons/gd32.svg", Gd32Icons::class.java)
    val ToolWindow: Icon = ProjectType
}
