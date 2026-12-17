import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(project(":finance-core"))
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(libs.sqlite.jdbc)
    implementation(libs.coroutines.swing)
    testImplementation(libs.junit)
}

tasks.test {
    useJUnit()
}

compose.desktop {
    application {
        mainClass = "com.myfinance.desktop.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Exe, TargetFormat.Msi)
            packageName = "MyFinance"
            packageVersion = "1.0.0"
            description = "Offline personal finance for this computer"
            vendor = "MyFinance"
            modules("java.sql", "jdk.unsupported")
            windows {
                menuGroup = "MyFinance"
                dirChooser = true
                perUserInstall = true
                upgradeUuid = "7c1a0e4a-6b2d-4f1e-9a55-3e8d2c7b91a4"
            }
        }
    }
}
