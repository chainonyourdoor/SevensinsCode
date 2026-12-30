package com.sevensins.code.ui.terminal

import com.termux.terminal.TerminalEmulator
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient

object ContainerTerminalSession {
    private val SAFE_NAME = Regex("^[a-zA-Z0-9_\\s.-]+$")

    fun create(
        sessionClient: TerminalSessionClient,
        containerName: String?
    ): TerminalSession {
        val safeName = containerName?.trim()?.takeIf { it.isNotEmpty() && SAFE_NAME.matches(it) }
        val shArg = if (safeName == null) {
            "su"
        } else {
            val escaped = safeName.replace("\"", "\\\"")
            "su -c 'PATH=/data/local/Droidspaces/bin:/data/local/droidspaces/bin:/usr/local/bin:/system/bin:\$PATH droidspaces -n \"$escaped\" enter root'"
        }
        return TerminalSession(
            "/system/bin/sh",
            "/sdcard",
            arrayOf("/system/bin/sh", "-c", shArg),
            buildEnv().toTypedArray(),
            TerminalEmulator.DEFAULT_TERMINAL_TRANSCRIPT_ROWS,
            sessionClient
        )
    }

    private fun buildEnv(): List<String> {
        val systemPath = System.getenv("PATH") ?: "/sbin:/system/bin:/system/xbin"
        val env = mutableListOf(
            "TERM=xterm-256color",
            "COLORTERM=truecolor",
            "LANG=C.UTF-8",
            "HOME=/root",
            "PATH=/data/local/Droidspaces/bin:/data/local/droidspaces/bin:$systemPath",
            "EXTERNAL_STORAGE=${System.getenv("EXTERNAL_STORAGE") ?: "/sdcard"}"
        )
        listOf(
            "ANDROID_ART_ROOT",
            "ANDROID_DATA",
            "ANDROID_I18N_ROOT",
            "ANDROID_ROOT",
            "ANDROID_RUNTIME_ROOT",
            "ANDROID_TZDATA_ROOT"
        ).forEach { key ->
            System.getenv(key)?.let { env.add("$key=$it") }
        }
        return env
    }
}
