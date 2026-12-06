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
        return File(dir, "package.json").isFile && File(dir, "node_modules").isDirectory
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
    // npm install. The .env encryption key is created once and kept on reinstall/update.
    private fun installCommand(): String {
        val keep = "-o Dpkg::Options::=--force-confdef -o Dpkg::Options::=--force-confold"
        return """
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
              cd freellmapi && git pull --ff-only
            else
              echo "Downloading FreeLLMAPI..."
              git clone https://github.com/tashfeenahmed/freellmapi.git
              cd freellmapi
            fi
            echo "Installing packages (about 1 GB, please wait)..."
            npm install --no-audit --no-fund
            if [ ! -f .env ]; then
              KEY=${'$'}(node -e 'console.log(require("crypto").randomBytes(32).toString("hex"))')
              printf "ENCRYPTION_KEY=%s\nPORT=3001\n" "${'$'}KEY" > .env
              chmod 600 .env
              echo "Created .env with a new encryption key (kept on future updates)."
            fi
            echo "Fixing tool permissions for Android..."
            for d in node_modules/.bin server/node_modules/.bin client/node_modules/.bin cli/node_modules/.bin shared/node_modules/.bin; do
              if [ -d "${'$'}d" ]; then chmod +x "${'$'}d"/* 2>/dev/null || true; fi
            done
            find . -name esbuild -path '*@esbuild*' -exec chmod +x {} + 2>/dev/null || true
            echo "Building FreeLLMAPI (one-time, a few minutes)..."
            npm run build
            echo "FreeLLMAPI installed. Start it, then open the dashboard to add free provider keys."
        """.trimIndent()
    }

    // Production mode, not the dev servers: upstream's dev boot refuses a fresh database
    // (it exits asking for a manual migration), and the dev pair (tsx watch + Vite under
    // concurrently --kill-others-on-fail) dies as a unit when either watcher fails on a
    // phone. The production server runs migrations itself, needs the .env key written at
    // install, and serves the built dashboard on the same port. Installs made before this
    // change have no build output, so the first Start builds once, then launches.
    // Both build paths chmod node_modules/.bin first: npm install on Android leaves the
    // tool shims (tsc, vite) and the esbuild binary without the execute bit, so the build
    // died with "sh: 1: tsc: Permission denied" (exit 126).
    private fun startCommand(): String =
        "cd ~/$DIR_NAME; " +
            "if [ ! -f server/dist/index.js ] || [ ! -f client/dist/index.html ]; then " +
            "echo 'Building FreeLLMAPI first (one-time, a few minutes)...' >> ~/$LOG_NAME; " +
            "for d in node_modules/.bin server/node_modules/.bin client/node_modules/.bin cli/node_modules/.bin shared/node_modules/.bin; do if [ -d \"\$d\" ]; then chmod +x \"\$d\"/* 2>/dev/null || true; fi; done; " +
            "find . -name esbuild -path '*@esbuild*' -exec chmod +x {} + 2>/dev/null || true; " +
            "npm run build >> ~/$LOG_NAME 2>&1 || { echo 'Build failed - see log' >> ~/$LOG_NAME; exit 1; }; fi; " +
            "NODE_ENV=production nohup node server/dist/index.js > ~/$LOG_NAME 2>&1 & echo \$! > ~/$PID_NAME; echo FreeLLMAPI starting..."

    private fun stopCommand(): String =
        "kill \$(cat ~/$PID_NAME 2>/dev/null) 2>/dev/null; pkill -f 'server/dist/index.js' 2>/dev/null; pkill -f freellmapi 2>/dev/null; echo FreeLLMAPI stopped."
}
