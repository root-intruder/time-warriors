package com.timewgui.domain.system

import java.io.File

/**
 * GNOME picks the window, dock, and app-switcher icon from a matching
 * `.desktop` entry, not from the AWT window icon. A Gradle-launched app has no
 * entry at all, so GNOME falls back to its generic gear icon.
 *
 * This installs a per-user entry with the same `StartupWMClass` that
 * [configureWindowClass] assigns to the toolkit, plus an icon stored outside
 * the build directory so it survives `./gradlew clean`.
 */
object LinuxDesktopIntegration {

    private const val WM_CLASS = "TimewGUI"
    private const val DESKTOP_FILE_NAME = "timewgui.desktop"

    private val isLinux: Boolean
        get() = System.getProperty("os.name").orEmpty().contains("linux", ignoreCase = true)

    /**
     * AWT derives WM_CLASS from the class that first touches the toolkit
     * (normally `com-timewgui-MainKt`). Give it the stable value the desktop
     * entry advertises. Requires `--add-opens=java.desktop/sun.awt.X11=ALL-UNNAMED`.
     */
    fun configureWindowClass() {
        if (!isLinux) return
        try {
            val toolkit = java.awt.Toolkit.getDefaultToolkit()
            val field = toolkit.javaClass.getDeclaredField("awtAppClassName")
            field.isAccessible = true
            field.set(null, WM_CLASS)
        } catch (_: Throwable) {
            // Best effort: older/newer JDKs may not expose this field.
        }
    }

    fun install() {
        if (!isLinux) return
        try {
            val dataHome = System.getenv("XDG_DATA_HOME")
                ?.takeIf { it.isNotBlank() }
                ?.let(::File)
                ?: File(System.getProperty("user.home"), ".local/share")

            val iconFile = File(dataHome, "timewgui/icon.png")
            iconFile.parentFile.mkdirs()
            val iconStream = javaClass.classLoader.getResourceAsStream("icon.png") ?: return
            iconStream.use { input ->
                iconFile.outputStream().use { output -> input.copyTo(output) }
            }

            val desktopFile = File(dataHome, "applications/$DESKTOP_FILE_NAME")
            desktopFile.parentFile.mkdirs()
            val entry = buildEntry(iconFile)
            if (desktopFile.readTextOrNull() == entry) return
            desktopFile.writeText(entry)

            runCatching {
                ProcessBuilder("update-desktop-database", desktopFile.parentFile.absolutePath)
                    .redirectErrorStream(true)
                    .start()
                    .waitFor()
            }
        } catch (_: Exception) {
            // Desktop integration must never prevent the app from starting.
        }
    }

    internal fun buildEntry(iconFile: File): String = buildString {
        appendLine("[Desktop Entry]")
        appendLine("Type=Application")
        appendLine("Version=1.0")
        appendLine("Name=TimewGUI")
        appendLine("Comment=A modern desktop GUI for Timewarrior")
        appendLine("Exec=${launchCommand()}")
        appendLine("Icon=${iconFile.absolutePath}")
        appendLine("Terminal=false")
        appendLine("Categories=Utility;")
        appendLine("StartupWMClass=$WM_CLASS")
        appendLine("X-GNOME-UsesNotifications=true")
        if (System.getProperty("jpackage.app-path") != null) {
            // The installed entry owns the launcher; this one only supplies the
            // StartupWMClass/icon association to the running window.
            appendLine("NoDisplay=true")
        }
    }

    private fun launchCommand(): String {
        val packagedPath = System.getProperty("jpackage.app-path")
        if (!packagedPath.isNullOrBlank()) return quote(packagedPath)

        val classPath = System.getProperty("java.class.path").orEmpty()
        val java = File(System.getProperty("java.home"), "bin/java").absolutePath
        return listOf(
            java,
            "--add-opens=java.desktop/sun.awt.X11=ALL-UNNAMED",
            "-cp",
            classPath,
            "com.timewgui.MainKt",
        ).joinToString(" ") { quote(it) }
    }

    private fun quote(value: String): String {
        val escaped = value
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("`", "\\`")
            .replace("$", "\\$")
            .replace("%", "%%")
        return "\"$escaped\""
    }

    private fun File.readTextOrNull(): String? = runCatching { readText() }.getOrNull()
}
