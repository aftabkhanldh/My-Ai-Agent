package me.rerere.rikkahub.data.github

/**
 * GitHub Actions workflow template for Godot 4 projects (such as AR11).
 * Imports the project headless and fails if GDScript/parse errors are reported, so RUAK AGENT
 * can inspect the logs and propose targeted fixes.
 */
object GodotWorkflowTemplate {
    const val WORKFLOW_PATH = ".github/workflows/godot-headless-check.yml"

    fun buildYaml(godotVersion: String = "4.3", projectDir: String = "."): String {
        val safeVersion = godotVersion.trim().ifEmpty { "4.3" }
            .replace(Regex("[^0-9.]"), "")
            .ifEmpty { "4.3" }
        val safeDir = projectDir.trim().ifEmpty { "." }
            .replace(Regex("[^A-Za-z0-9._/-]"), "")
            .ifEmpty { "." }
        return """
            name: Godot Headless Import & Script Check

            on:
              push:
                branches: [ main, master, 'ruak-agent/**', 'upgrade/**' ]
              pull_request:
              workflow_dispatch:

            jobs:
              godot-check:
                runs-on: ubuntu-latest
                timeout-minutes: 20

                steps:
                  - name: Checkout repository
                    uses: actions/checkout@v4

                  - name: Download Godot $safeVersion headless binary
                    run: |
                      GODOT_VER="$safeVersion"
                      URL="https://github.com/godotengine/godot/releases/download/${'$'}{GODOT_VER}-stable/Godot_v${'$'}{GODOT_VER}-stable_linux.x86_64.zip"
                      curl -fsSL "${'$'}URL" -o /tmp/godot.zip
                      unzip -q /tmp/godot.zip -d /tmp/godot
                      mv /tmp/godot/Godot_v${'$'}{GODOT_VER}-stable_linux.x86_64 /tmp/godot-bin
                      chmod +x /tmp/godot-bin
                      /tmp/godot-bin --version

                  - name: Import project headless and check script errors
                    run: |
                      set -o pipefail
                      LOG_FILE="godot_check.log"
                      /tmp/godot-bin --headless --path "$safeDir" --editor --quit 2>&1 | tee "${'$'}LOG_FILE"
                      echo "--- Checking GDScript / scene parse errors ---"
                      if grep -E "SCRIPT ERROR:|Parse Error:|ERROR: Failed to load script|ERROR: Cannot open file" "${'$'}LOG_FILE"; then
                        echo "::error::Godot headless check detected script/resource errors above."
                        exit 1
                      fi
                      echo "OK: Godot headless import completed with zero script/parse errors."

                  - name: Upload Godot check log
                    if: always()
                    uses: actions/upload-artifact@v4
                    with:
                      name: godot-check-log
                      path: godot_check.log
                      if-no-files-found: ignore
                      retention-days: 7
        """.trimIndent() + "\n"
    }
}
