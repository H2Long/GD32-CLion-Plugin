package io.github.gd32assistant.ide

import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptor
import com.intellij.openapi.project.Project
import java.awt.BorderLayout
import javax.swing.JButton
import javax.swing.JPanel
import javax.swing.JTextField

/**
 * Text field with a browse button. Implemented directly on top of the public FileChooser API so
 * the settings page stays independent of the (frequently changing) TextFieldWithBrowseButton
 * helper and works with paths that contain spaces or CJK characters.
 */
class PathInputField(
    private val chooseDirectory: Boolean = false,
    placeholder: String = "",
    private val project: Project? = null,
) : JPanel(BorderLayout(4, 0)) {

    val textField = JTextField().apply { toolTipText = placeholder }

    init {
        val browse = JButton("浏览…")
        browse.addActionListener { browse() }
        add(textField, BorderLayout.CENTER)
        add(browse, BorderLayout.EAST)
    }

    var text: String
        get() = textField.text.trim()
        set(value) {
            if (textField.text != value) textField.text = value
        }

    private fun browse() {
        val descriptor = FileChooserDescriptor(
            !chooseDirectory, chooseDirectory, false, false, false, false,
        )
        val chosen = FileChooser.chooseFiles(descriptor, this, project, null).firstOrNull() ?: return
        textField.text = chosen.path
    }
}
