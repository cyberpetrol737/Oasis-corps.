package com.example.data.projects

import com.example.domain.model.BuildCompatibility
import com.example.domain.model.ProjectFramework
import com.example.domain.model.ProjectType

data class TemplateEntrySpec(
  val path: String,
  val isDirectory: Boolean,
  val content: String? = null,
)

data class ProjectTemplate(
  val templateId: String,
  val displayName: String,
  val description: String,
  val projectType: ProjectType,
  val framework: ProjectFramework,
  val runtimeName: String,
  val buildCompatibility: BuildCompatibility,
  val requiredDependencies: List<String>,
  val generateEntries: (projectName: String, description: String, projectId: String) -> List<TemplateEntrySpec>,
)

object ProjectTemplateRegistry {

  private val templates: List<ProjectTemplate> =
    listOf(
      androidKotlinComposeTemplate(),
      webReactTsTemplate(),
      webVanillaTemplate(),
      websiteStaticTemplate(),
      gameWebCanvasTemplate(),
      gameGodotTemplate(),
      gameBlankTemplate(),
      pythonStandardTemplate(),
      pythonScriptTemplate(),
      cppCmakeTemplate(),
      cppStandardTemplate(),
      tsModuleTemplate(),
      jsModuleTemplate(),
      blankProjectTemplate(),
    )

  fun getAllTemplates(): List<ProjectTemplate> = templates

  fun findForFramework(framework: ProjectFramework): ProjectTemplate =
    templates.firstOrNull { it.framework == framework } ?: blankProjectTemplate()

  fun findById(templateId: String): ProjectTemplate? =
    templates.firstOrNull { it.templateId == templateId }

  private fun dir(path: String) = TemplateEntrySpec(path = path, isDirectory = true, content = null)

  private fun file(path: String, content: String) =
    TemplateEntrySpec(path = path, isDirectory = false, content = content)

  private fun androidKotlinComposeTemplate(): ProjectTemplate =
    ProjectTemplate(
      templateId = "android_kotlin_compose",
      displayName = "Android Kotlin + Compose",
      description = ProjectFramework.KOTLIN_COMPOSE.description,
      projectType = ProjectType.ANDROID_APP,
      framework = ProjectFramework.KOTLIN_COMPOSE,
      runtimeName = ProjectFramework.KOTLIN_COMPOSE.runtimeName,
      buildCompatibility = BuildCompatibility.NATIVE_ANDROID_APK,
      requiredDependencies = listOf("androidx.activity:activity-compose", "androidx.compose.material3"),
    ) { name, desc, _ ->
      val pkgSegment = ProjectValidation.sanitizePackageSegment(name)
      val pkg = "com.oasis.$pkgSegment"
      listOf(
        dir("app"),
        dir("app/src"),
        dir("app/src/main"),
        dir("app/src/main/java"),
        dir("app/src/main/java/com"),
        dir("app/src/main/java/com/oasis"),
        dir("app/src/main/java/com/oasis/$pkgSegment"),
        dir("app/src/main/res"),
        dir("app/src/main/res/values"),
        file(
          "settings.gradle.kts",
          """
          pluginManagement {
              repositories {
                  google()
                  mavenCentral()
                  gradlePluginPortal()
              }
          }
          rootProject.name = "$name"
          include(":app")
          """.trimIndent(),
        ),
        file(
          "build.gradle.kts",
          """
          plugins {
              id("com.android.application") version "8.7.0" apply false
              id("org.jetbrains.kotlin.android") version "2.1.0" apply false
              id("org.jetbrains.kotlin.plugin.compose") version "2.1.0" apply false
          }
          """.trimIndent(),
        ),
        file(
          "app/build.gradle.kts",
          """
          plugins {
              id("com.android.application")
              id("org.jetbrains.kotlin.android")
              id("org.jetbrains.kotlin.plugin.compose")
          }

          android {
              namespace = "$pkg"
              compileSdk = 35
              defaultConfig {
                  applicationId = "$pkg"
                  minSdk = 24
                  targetSdk = 35
                  versionCode = 1
                  versionName = "1.0"
              }
              buildFeatures { compose = true }
          }

          dependencies {
              implementation(platform("androidx.compose:compose-bom:2024.09.00"))
              implementation("androidx.activity:activity-compose:1.9.3")
              implementation("androidx.compose.material3:material3")
          }
          """.trimIndent(),
        ),
        file(
          "app/src/main/AndroidManifest.xml",
          """
          <manifest xmlns:android="http://schemas.android.com/apk/res/android">
              <application
                  android:label="@string/app_name">
                  <activity
                      android:name=".MainActivity"
                      android:exported="true">
                      <intent-filter>
                          <action android:name="android.intent.action.MAIN" />
                          <category android:name="android.intent.category.LAUNCHER" />
                      </intent-filter>
                  </activity>
              </application>
          </manifest>
          """.trimIndent(),
        ),
        file(
          "app/src/main/java/com/oasis/$pkgSegment/MainActivity.kt",
          """
          package $pkg

          import android.os.Bundle
          import androidx.activity.ComponentActivity
          import androidx.activity.compose.setContent
          import androidx.compose.material3.MaterialTheme
          import androidx.compose.material3.Surface
          import androidx.compose.material3.Text

          class MainActivity : ComponentActivity() {
              override fun onCreate(savedInstanceState: Bundle?) {
                  super.onCreate(savedInstanceState)
                  setContent {
                      MaterialTheme {
                          Surface {
                              Text("$name")
                          }
                      }
                  }
              }
          }
          """.trimIndent(),
        ),
        file(
          "app/src/main/res/values/strings.xml",
          """
          <resources>
              <string name="app_name">$name</string>
          </resources>
          """.trimIndent(),
        ),
        file("README.md", "# $name\n\n${desc.ifBlank { "Android Kotlin + Jetpack Compose project." }}\n"),
      )
    }

  private fun webReactTsTemplate(): ProjectTemplate =
    ProjectTemplate(
      templateId = "web_react_ts",
      displayName = "React + TypeScript",
      description = ProjectFramework.REACT_TS.description,
      projectType = ProjectType.WEB_APP,
      framework = ProjectFramework.REACT_TS,
      runtimeName = ProjectFramework.REACT_TS.runtimeName,
      buildCompatibility = BuildCompatibility.WEB_WRAPPER_CANDIDATE,
      requiredDependencies = listOf("react", "react-dom", "typescript"),
    ) { name, desc, _ ->
      val slug = ProjectValidation.sanitizePackageSegment(name)
      listOf(
        dir("src"),
        dir("src/styles"),
        dir("public"),
        file(
          "package.json",
          """
          {
            "name": "$slug",
            "private": true,
            "version": "0.1.0",
            "type": "module",
            "scripts": {
              "dev": "vite",
              "build": "vite build"
            },
            "dependencies": {
              "react": "^19.0.0",
              "react-dom": "^19.0.0"
            },
            "devDependencies": {
              "typescript": "^5.7.0",
              "vite": "^6.0.0"
            }
          }
          """.trimIndent(),
        ),
        file(
          "tsconfig.json",
          """
          {
            "compilerOptions": {
              "target": "ES2022",
              "module": "ESNext",
              "jsx": "react-jsx",
              "strict": true
            },
            "include": ["src"]
          }
          """.trimIndent(),
        ),
        file(
          "index.html",
          """
          <!doctype html>
          <html lang="en">
            <head>
              <meta charset="UTF-8" />
              <meta name="viewport" content="width=device-width, initial-scale=1.0" />
              <title>$name</title>
            </head>
            <body>
              <div id="root"></div>
              <script type="module" src="/src/main.tsx"></script>
            </body>
          </html>
          """.trimIndent(),
        ),
        file(
          "src/main.tsx",
          """
          import { StrictMode } from 'react';
          import { createRoot } from 'react-dom/client';
          import App from './App';
          import './styles/app.css';

          createRoot(document.getElementById('root')!).render(
            <StrictMode>
              <App />
            </StrictMode>,
          );
          """.trimIndent(),
        ),
        file(
          "src/App.tsx",
          """
          export default function App() {
            return (
              <main className="app-shell">
                <h1>$name</h1>
                <p>${desc.ifBlank { "Initialized in Oasis Corp." }}</p>
              </main>
            );
          }
          """.trimIndent(),
        ),
        file(
          "src/styles/app.css",
          """
          body {
            margin: 0;
            font-family: system-ui, -apple-system, sans-serif;
            background: #0b0b0d;
            color: #f5f5f7;
          }
          .app-shell {
            padding: 24px;
            max-width: 720px;
            margin: 0 auto;
          }
          """.trimIndent(),
        ),
        file("public/robots.txt", "User-agent: *\nAllow: /\n"),
        file("README.md", "# $name\n\n${desc.ifBlank { "React + TypeScript web application." }}\n"),
      )
    }

  private fun webVanillaTemplate(): ProjectTemplate =
    ProjectTemplate(
      templateId = "web_vanilla",
      displayName = "Vanilla Web App",
      description = ProjectFramework.VANILLA_WEB.description,
      projectType = ProjectType.WEB_APP,
      framework = ProjectFramework.VANILLA_WEB,
      runtimeName = ProjectFramework.VANILLA_WEB.runtimeName,
      buildCompatibility = BuildCompatibility.WEB_WRAPPER_CANDIDATE,
      requiredDependencies = emptyList(),
    ) { name, desc, _ ->
      val slug = ProjectValidation.sanitizePackageSegment(name)
      listOf(
        dir("src"),
        file("package.json", "{\n  \"name\": \"$slug\",\n  \"version\": \"0.1.0\",\n  \"private\": true\n}\n"),
        file(
          "index.html",
          """
          <!doctype html>
          <html lang="en">
          <head>
            <meta charset="UTF-8" />
            <meta name="viewport" content="width=device-width, initial-scale=1.0" />
            <title>$name</title>
            <link rel="stylesheet" href="src/styles.css" />
          </head>
          <body>
            <main id="app"><h1>$name</h1></main>
            <script src="src/main.js"></script>
          </body>
          </html>
          """.trimIndent(),
        ),
        file("src/styles.css", "body { font-family: sans-serif; margin: 24px; background: #0b0b0d; color: #f5f5f7; }\n"),
        file("src/main.js", "console.log('$name ready');\n"),
        file("README.md", "# $name\n\n${desc.ifBlank { "Vanilla web application." }}\n"),
      )
    }

  private fun websiteStaticTemplate(): ProjectTemplate =
    ProjectTemplate(
      templateId = "website_static",
      displayName = "Static Website",
      description = ProjectFramework.STATIC_SITE.description,
      projectType = ProjectType.WEBSITE,
      framework = ProjectFramework.STATIC_SITE,
      runtimeName = ProjectFramework.STATIC_SITE.runtimeName,
      buildCompatibility = BuildCompatibility.WEB_WRAPPER_CANDIDATE,
      requiredDependencies = emptyList(),
    ) { name, desc, _ ->
      listOf(
        dir("assets"),
        file(
          "index.html",
          """
          <!doctype html>
          <html lang="en">
          <head>
            <meta charset="UTF-8" />
            <meta name="viewport" content="width=device-width, initial-scale=1.0" />
            <title>$name</title>
            <link rel="stylesheet" href="styles.css" />
          </head>
          <body>
            <header><h1>$name</h1></header>
            <main><p>${desc.ifBlank { "Static website workspace." }}</p></main>
            <script src="script.js"></script>
          </body>
          </html>
          """.trimIndent(),
        ),
        file("styles.css", "body { margin: 0; padding: 24px; font-family: sans-serif; }\n"),
        file("script.js", "document.addEventListener('DOMContentLoaded', () => {});\n"),
        file("assets/.gitkeep", ""),
        file("README.md", "# $name\n\n${desc.ifBlank { "Static HTML/CSS/JS website." }}\n"),
      )
    }

  private fun gameWebCanvasTemplate(): ProjectTemplate =
    ProjectTemplate(
      templateId = "game_web_canvas",
      displayName = "HTML5 Canvas Game",
      description = ProjectFramework.WEB_GAME.description,
      projectType = ProjectType.GAME,
      framework = ProjectFramework.WEB_GAME,
      runtimeName = ProjectFramework.WEB_GAME.runtimeName,
      buildCompatibility = BuildCompatibility.WEB_WRAPPER_CANDIDATE,
      requiredDependencies = emptyList(),
    ) { name, desc, _ ->
      listOf(
        dir("assets"),
        file(
          "index.html",
          """
          <!doctype html>
          <html lang="en">
          <head>
            <meta charset="UTF-8" />
            <meta name="viewport" content="width=device-width, initial-scale=1.0" />
            <title>$name</title>
            <link rel="stylesheet" href="styles.css" />
          </head>
          <body>
            <canvas id="stage" width="480" height="800"></canvas>
            <script src="game.js"></script>
          </body>
          </html>
          """.trimIndent(),
        ),
        file("styles.css", "body { margin: 0; background: #000; display: grid; place-items: center; height: 100vh; }\n"),
        file(
          "game.js",
          """
          const canvas = document.getElementById('stage');
          const ctx = canvas.getContext('2d');
          function loop() {
            ctx.fillStyle = '#0b0b0d';
            ctx.fillRect(0, 0, canvas.width, canvas.height);
            requestAnimationFrame(loop);
          }
          requestAnimationFrame(loop);
          """.trimIndent(),
        ),
        file("assets/.gitkeep", ""),
        file("README.md", "# $name\n\n${desc.ifBlank { "HTML5 Canvas 2D game workspace." }}\n"),
      )
    }

  private fun gameGodotTemplate(): ProjectTemplate =
    ProjectTemplate(
      templateId = "game_godot",
      displayName = "Godot Project",
      description = ProjectFramework.GODOT_PROJECT.description,
      projectType = ProjectType.GAME,
      framework = ProjectFramework.GODOT_PROJECT,
      runtimeName = ProjectFramework.GODOT_PROJECT.runtimeName,
      buildCompatibility = BuildCompatibility.SOURCE_ONLY_REQUIRES_TOOLCHAIN,
      requiredDependencies = emptyList(),
    ) { name, desc, _ ->
      listOf(
        dir("scenes"),
        dir("scripts"),
        file(
          "project.godot",
          """
          ; Engine configuration file.
          config_version=5

          [application]
          config/name="$name"
          run/main_scene="res://scenes/main.tscn"
          """.trimIndent(),
        ),
        file("scenes/main.tscn", "[gd_scene format=3]\n\n[node name=\"Main\" type=\"Node2D\"]\n"),
        file("scripts/main.gd", "extends Node2D\n\nfunc _ready() -> void:\n\tpass\n"),
        file("README.md", "# $name\n\n${desc.ifBlank { "Godot 4 project structure." }}\n"),
      )
    }

  private fun gameBlankTemplate(): ProjectTemplate =
    ProjectTemplate(
      templateId = "game_blank",
      displayName = "Blank Game",
      description = ProjectFramework.BLANK_GAME.description,
      projectType = ProjectType.GAME,
      framework = ProjectFramework.BLANK_GAME,
      runtimeName = ProjectFramework.BLANK_GAME.runtimeName,
      buildCompatibility = BuildCompatibility.SOURCE_ONLY_REQUIRES_TOOLCHAIN,
      requiredDependencies = emptyList(),
    ) { name, desc, _ ->
      listOf(
        dir("src"),
        dir("assets"),
        file("src/.gitkeep", ""),
        file("assets/.gitkeep", ""),
        file("README.md", "# $name\n\n${desc.ifBlank { "Blank game workspace." }}\n"),
      )
    }

  private fun pythonStandardTemplate(): ProjectTemplate =
    ProjectTemplate(
      templateId = "python_standard",
      displayName = "Standard Python Project",
      description = ProjectFramework.PYTHON_STANDARD.description,
      projectType = ProjectType.PYTHON,
      framework = ProjectFramework.PYTHON_STANDARD,
      runtimeName = ProjectFramework.PYTHON_STANDARD.runtimeName,
      buildCompatibility = BuildCompatibility.SOURCE_ONLY_REQUIRES_TOOLCHAIN,
      requiredDependencies = emptyList(),
    ) { name, desc, _ ->
      listOf(
        dir("src"),
        file("main.py", "from src.app import run\n\nif __name__ == '__main__':\n    run()\n"),
        file("src/__init__.py", ""),
        file("src/app.py", "def run() -> None:\n    print('$name initialized')\n"),
        file("requirements.txt", "# Add Python dependencies here\n"),
        file("README.md", "# $name\n\n${desc.ifBlank { "Standard Python project." }}\n"),
      )
    }

  private fun pythonScriptTemplate(): ProjectTemplate =
    ProjectTemplate(
      templateId = "python_script",
      displayName = "Script Python Project",
      description = ProjectFramework.PYTHON_SCRIPT.description,
      projectType = ProjectType.PYTHON,
      framework = ProjectFramework.PYTHON_SCRIPT,
      runtimeName = ProjectFramework.PYTHON_SCRIPT.runtimeName,
      buildCompatibility = BuildCompatibility.SOURCE_ONLY_REQUIRES_TOOLCHAIN,
      requiredDependencies = emptyList(),
    ) { name, desc, _ ->
      listOf(
        file("main.py", "def main() -> None:\n    print('$name')\n\nif __name__ == '__main__':\n    main()\n"),
        file("README.md", "# $name\n\n${desc.ifBlank { "Single-script Python workspace." }}\n"),
      )
    }

  private fun cppCmakeTemplate(): ProjectTemplate =
    ProjectTemplate(
      templateId = "cpp_cmake",
      displayName = "CMake C++ Project",
      description = ProjectFramework.CPP_CMAKE.description,
      projectType = ProjectType.CPP,
      framework = ProjectFramework.CPP_CMAKE,
      runtimeName = ProjectFramework.CPP_CMAKE.runtimeName,
      buildCompatibility = BuildCompatibility.SOURCE_ONLY_REQUIRES_TOOLCHAIN,
      requiredDependencies = emptyList(),
    ) { name, desc, _ ->
      val target = ProjectValidation.sanitizePackageSegment(name)
      listOf(
        dir("src"),
        dir("include"),
        file(
          "CMakeLists.txt",
          """
          cmake_minimum_required(VERSION 3.20)
          project($target LANGUAGES CXX)

          set(CMAKE_CXX_STANDARD 17)
          set(CMAKE_CXX_STANDARD_REQUIRED ON)

          add_executable($target src/main.cpp)
          target_include_directories($target PRIVATE include)
          """.trimIndent(),
        ),
        file("include/app.hpp", "#pragma once\n\nconst char* app_name();\n"),
        file(
          "src/main.cpp",
          """
          #include <iostream>
          #include "app.hpp"

          const char* app_name() { return "$name"; }

          int main() {
              std::cout << app_name() << '\n';
              return 0;
          }
          """.trimIndent(),
        ),
        file("README.md", "# $name\n\n${desc.ifBlank { "CMake C++17 project." }}\n"),
      )
    }

  private fun cppStandardTemplate(): ProjectTemplate =
    ProjectTemplate(
      templateId = "cpp_standard",
      displayName = "Standard C++ Source",
      description = ProjectFramework.CPP_STANDARD.description,
      projectType = ProjectType.CPP,
      framework = ProjectFramework.CPP_STANDARD,
      runtimeName = ProjectFramework.CPP_STANDARD.runtimeName,
      buildCompatibility = BuildCompatibility.SOURCE_ONLY_REQUIRES_TOOLCHAIN,
      requiredDependencies = emptyList(),
    ) { name, desc, _ ->
      listOf(
        file(
          "main.cpp",
          """
          #include <iostream>

          int main() {
              std::cout << "$name" << '\n';
              return 0;
          }
          """.trimIndent(),
        ),
        file("README.md", "# $name\n\n${desc.ifBlank { "Standard C++ source project." }}\n"),
      )
    }

  private fun tsModuleTemplate(): ProjectTemplate =
    ProjectTemplate(
      templateId = "ts_module",
      displayName = "TypeScript Module",
      description = ProjectFramework.TS_MODULE.description,
      projectType = ProjectType.JS_TS,
      framework = ProjectFramework.TS_MODULE,
      runtimeName = ProjectFramework.TS_MODULE.runtimeName,
      buildCompatibility = BuildCompatibility.SOURCE_ONLY_REQUIRES_TOOLCHAIN,
      requiredDependencies = listOf("typescript"),
    ) { name, desc, _ ->
      val slug = ProjectValidation.sanitizePackageSegment(name)
      listOf(
        dir("src"),
        file("package.json", "{\n  \"name\": \"$slug\",\n  \"version\": \"0.1.0\",\n  \"type\": \"module\"\n}\n"),
        file("tsconfig.json", "{\n  \"compilerOptions\": { \"target\": \"ES2022\", \"strict\": true }\n}\n"),
        file("src/index.ts", "export const projectName = '$name';\n"),
        file("README.md", "# $name\n\n${desc.ifBlank { "TypeScript module workspace." }}\n"),
      )
    }

  private fun jsModuleTemplate(): ProjectTemplate =
    ProjectTemplate(
      templateId = "js_module",
      displayName = "JavaScript Module",
      description = ProjectFramework.JS_MODULE.description,
      projectType = ProjectType.JS_TS,
      framework = ProjectFramework.JS_MODULE,
      runtimeName = ProjectFramework.JS_MODULE.runtimeName,
      buildCompatibility = BuildCompatibility.SOURCE_ONLY_REQUIRES_TOOLCHAIN,
      requiredDependencies = emptyList(),
    ) { name, desc, _ ->
      val slug = ProjectValidation.sanitizePackageSegment(name)
      listOf(
        dir("src"),
        file("package.json", "{\n  \"name\": \"$slug\",\n  \"version\": \"0.1.0\",\n  \"type\": \"module\"\n}\n"),
        file("src/index.js", "export const projectName = '$name';\n"),
        file("README.md", "# $name\n\n${desc.ifBlank { "JavaScript module workspace." }}\n"),
      )
    }

  private fun blankProjectTemplate(): ProjectTemplate =
    ProjectTemplate(
      templateId = "blank_project",
      displayName = "Blank Project",
      description = ProjectFramework.NONE.description,
      projectType = ProjectType.BLANK,
      framework = ProjectFramework.NONE,
      runtimeName = ProjectFramework.NONE.runtimeName,
      buildCompatibility = BuildCompatibility.SOURCE_ONLY_REQUIRES_TOOLCHAIN,
      requiredDependencies = emptyList(),
    ) { name, desc, id ->
      listOf(
        file("README.md", "# $name\n\n${desc.ifBlank { "Blank Oasis Corp workspace." }}\n"),
        file(
          "oasis.project.json",
          "{\n  \"id\": \"$id\",\n  \"name\": \"$name\",\n  \"type\": \"BLANK\"\n}\n",
        ),
      )
    }
}
