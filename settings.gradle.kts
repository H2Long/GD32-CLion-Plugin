pluginManagement {
    // Optional mirror for slow networks; opt in from the untracked local.properties file:
    //   gd32.mirrors=aliyun
    val useMirror = runCatching {
        val props = java.util.Properties()
        val file = file("local.properties")
        if (file.isFile) file.inputStream().use { props.load(it) }
        props.getProperty("gd32.mirrors") == "aliyun"
    }.getOrDefault(false)

    repositories {
        if (useMirror) {
            maven("https://maven.aliyun.com/repository/gradle-plugin")
            maven("https://maven.aliyun.com/repository/public")
        }
        gradlePluginPortal()
        mavenCentral()
    }
}

rootProject.name = "gd32-assistant"
