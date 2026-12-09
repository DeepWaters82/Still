buildscript {
  repositories {
    google()
    mavenCentral()
  }
  // Kotlin intégré à AGP 9, en version 2.4 (celle déjà utilisée sur ce poste).
  dependencies { classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.21") }
}

plugins {
  id("com.android.application") version "9.1.1" apply false
}
