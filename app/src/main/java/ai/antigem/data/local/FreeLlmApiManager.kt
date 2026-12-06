package ai.antigem.data.local

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * FreeLLMAPI on this phone: a self-hosted router (tashfeenahmed/freellmapi, MIT) that stacks many
 * providers' free tiers behind one local endpoint and falls over to the next provider when one is
 * rate-limited. It runs in IDM's Linux environment (the documented Android/Termux route); the agent
 * presets point at http://127.0.0.1:3001. Provider keys live in its own dashboard, never here.
 */
object FreeLlmApiManager {
    const val API_BASE_URL = "http://127.0.0.1:3001/v1"
    const val DASHBOARD_URL = "http://127.0.0.1:3001"

    private const val DIR_NAME = "freellmapi"
    private const val LOG_NAME = "freellmapi.log"
    private const val PID_NAME = "freellmapi.pid"

    fun installDir(context: Context): File = File(LocalEnvironmentManager.getHomeDir(context), DIR_NAME)

    fun isInstalled(context: Context): Boolean {
        val dir = installDir(context)
        // Build output required too: a failed install leaves a partial node_modules behind, and
        // counting that as installed hid the Install button, so there was no way to retry.
        return File(dir, "package.json").isFile && File(dir, "node_modules").isDirectory &&
            File(dir, "server/dist/index.js").isFile && File(dir, "client/dist/index.html").isFile
    }

    /** Any HTTP answer from the local API means the router is up (401 without a key still counts). */
    suspend fun isRunning(): Boolean = withContext(Dispatchers.IO) {
        try {
            val conn = URL("$API_BASE_URL/models").openConnection() as HttpURLConnection
            conn.connectTimeout = 1500
            conn.readTimeout = 1500
            conn.responseCode > 0
        } catch (_: Exception) {
            false
        }
    }

    suspend fun install(context: Context, onLogLine: (String) -> Unit): LocalCommandResult =
        LocalEnvironmentManager.executeCommandLive(context, installCommand(), onLogLine)

    suspend fun start(context: Context): LocalCommandResult =
        LocalEnvironmentManager.executeCommand(startCommand(), context = context, timeoutSeconds = 1200)

    suspend fun stop(context: Context): LocalCommandResult =
        LocalEnvironmentManager.executeCommand(stopCommand(), context = context, timeoutSeconds = 30)

    suspend fun logTail(context: Context, lines: Int = 40): String =
        LocalEnvironmentManager.executeCommand(
            "tail -n $lines ~/$LOG_NAME 2>/dev/null || echo 'No log yet.'",
            context = context,
            timeoutSeconds = 15
        ).output

    // Termux route from the project's own Android guide: Node 22.13+ (for node:sqlite), git clone,
    // npm install. The .env encryption key is created once and kept on reinstall/update. The build
    // itself runs through node directly (see buildCommand) — never through npm's .bin shims. The
    // package install retries (a 1 GB download on a phone flakes), ignores engine ranges
    // (EBADENGINE is only a warning upstream), and on Android falls back to --ignore-scripts:
    // native install scripts (better-sqlite3) cannot build there and are not needed, since
    // upstream uses node:sqlite on Android. On Linux (chroot) scripts stay on: better-sqlite3
    // is the database driver there and needs its install step.
    private fun installCommand(): String {
        val keep = "-o Dpkg::Options::=--force-confdef -o Dpkg::Options::=--force-confold"
        val head = """
            set -e
            echo "FreeLLMAPI install: checking Node.js (needs 22.13 or newer)..."
            need_node=1
            if command -v node >/dev/null 2>&1; then
              v=${'$'}(node --version | sed 's/^v//')
              major=${'$'}(echo "${'$'}v" | cut -d. -f1)
              minor=${'$'}(echo "${'$'}v" | cut -d. -f2)
              if [ "${'$'}major" -gt 22 ] || { [ "${'$'}major" -eq 22 ] && [ "${'$'}minor" -ge 13 ]; }; then need_node=0; fi
              echo "Found Node ${'$'}v"
            fi
            if [ "${'$'}need_node" -eq 1 ]; then
              echo "Installing Node.js LTS and git (this can take a few minutes)..."
              apt-get update -q
              DEBIAN_FRONTEND=noninteractive apt-get install -y -q $keep nodejs-lts git || DEBIAN_FRONTEND=noninteractive apt-get install -y -q $keep nodejs git
            fi
            command -v git >/dev/null 2>&1 || { apt-get update -q; DEBIAN_FRONTEND=noninteractive apt-get install -y -q $keep git; }
            echo "Node: ${'$'}(node --version)"
            cd ~
            if [ -d freellmapi/.git ]; then
              echo "Updating existing FreeLLMAPI..."
              cd freellmapi && { git pull --ff-only || echo "Update skipped (local changes) - keeping current version."; }
            else
              echo "Downloading FreeLLMAPI..."
              git clone https://github.com/tashfeenahmed/freellmapi.git
              cd freellmapi
            fi
            echo "Installing packages (about 1 GB, please wait)..."
            export npm_config_engine_strict=false
            ok=0
            for try in 1 2 3; do
              if npm install --no-audit --no-fund; then ok=1; break; fi
              echo "Package install failed (try ${'$'}try of 3) - retrying..."
              sleep 5
            done
            if [ "${'$'}ok" -eq 0 ] && [ "${'$'}(node -p process.platform)" = "android" ]; then
              echo "Retrying without install scripts (Android uses built-in SQLite)..."
              if npm install --no-audit --no-fund --ignore-scripts; then ok=1; fi
            fi
            [ "${'$'}ok" -eq 1 ] || { echo "Package install failed - check internet and tap Install again."; exit 1; }
            if [ ! -f .env ]; then
              KEY=${'$'}(node -e 'console.log(require("crypto").randomBytes(32).toString("hex"))')
              printf "ENCRYPTION_KEY=%s\nPORT=3001\n" "${'$'}KEY" > .env
              chmod 600 .env
              echo "Created .env with a new encryption key (kept on future updates)."
            fi
            echo "Building FreeLLMAPI (one-time, a few minutes)..."
        """.trimIndent()
        val tail = """
            echo "FreeLLMAPI installed. Start it, then open the dashboard to add free provider keys."
        """.trimIndent()
        return head + "\n" + buildCommand() + "\n" + tail
    }

    // Production mode, not the dev servers: upstream's dev boot refuses a fresh database
    // (it exits asking for a manual migration), and the dev pair (tsx watch + Vite under
    // concurrently --kill-others-on-fail) dies as a unit when either watcher fails on a
    // phone. The production server runs migrations itself, needs the .env key written at
    // install, and serves the built dashboard on the same port. Installs made before this
    // change have no build output, so the first Start builds once, then launches.
    private fun startCommand(): String =
        "cd ~/$DIR_NAME; " +
            "if [ ! -f server/dist/index.js ] || [ ! -f client/dist/index.html ]; then " +
            "echo 'Building FreeLLMAPI first (one-time, a few minutes)...' >> ~/$LOG_NAME; " +
            "{ " + buildCommand().replace("\n", "; ") + "; } >> ~/$LOG_NAME 2>&1 || { echo 'Build failed - see log' >> ~/$LOG_NAME; exit 1; }; fi; " +
            "NODE_ENV=production nohup node server/dist/index.js > ~/$LOG_NAME 2>&1 & echo \$! > ~/$PID_NAME; echo FreeLLMAPI starting..."

    // Build without npm's .bin shims: Android leaves the shims (tsc, vite) and their targets
    // without a usable execute bit in the app home, so `npm run build` died with
    // "sh: 1: tsc: Permission denied" even after chmod +x. Running the tools through node
    // directly needs no execute bit at all. Each tool is resolved from its own workspace
    // (server/cli pin different TypeScript versions) via its package.json, which stays
    // resolvable even where package "exports" hide the bin subpath. The client skips its
    // `tsc -b` type-check (vite transpiles; type-checking adds nothing at runtime). The
    // esbuild binary is still chmod'ed: vite may spawn it, and where the filesystem honours
    // the bit that is the difference.
    private fun buildCommand(): String = """
        find . -name esbuild -path '*@esbuild*' -exec chmod +x {} + 2>/dev/null || true
        node "${'$'}(node -e 'console.log(require.resolve("typescript/package.json",{paths:[process.cwd()+"/server"]}).replace(/package\.json${'$'}/,"bin/tsc"))')" -p server/tsconfig.json
        node "${'$'}(node -e 'console.log(require.resolve("typescript/package.json",{paths:[process.cwd()+"/cli"]}).replace(/package\.json${'$'}/,"bin/tsc"))')" -p cli/tsconfig.json
        (cd client && node "${'$'}(node -e 'console.log(require.resolve("vite/package.json",{paths:[process.cwd()]}).replace(/package\.json${'$'}/,"bin/vite.js"))')" build)
    """.trimIndent()

    private fun stopCommand(): String =
        "kill \$(cat ~/$PID_NAME 2>/dev/null) 2>/dev/null; pkill -f 'server/dist/index.js' 2>/dev/null; pkill -f freellmapi 2>/dev/null; echo FreeLLMAPI stopped."
}
