package com.aiceviri.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel

@Composable
fun AppRoot(micGranted: Boolean, onRequestPermission: () -> Unit) {
    val vm: TranslatorViewModel = viewModel()
    val state by vm.state.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val headset by vm.headset.collectAsStateWithLifecycle()

    BackHandler(enabled = state.screen != Screen.HOME && state.screen != Screen.WELCOME) { vm.back() }

    when (state.screen) {
        Screen.WELCOME -> WelcomeScreen(
            settings = settings,
            headset = headset,
            accountBusy = state.accountBusy,
            accountMessage = state.accountMessage,
            onLanguageA = { lang -> vm.updateSettings { it.copy(languageA = lang) } },
            onLanguageB = { lang -> vm.updateSettings { it.copy(languageB = lang) } },
            onSwap = vm::swapLanguages,
            onConnect = { url, done -> vm.connectServer(url, done) },
            onUseOwnKey = { vm.finishOnboarding(); vm.openSettings() },
            onFinish = vm::finishOnboarding,
        )
        Screen.HOME -> HomeScreen(
            settings = settings,
            headset = headset,
            micGranted = micGranted,
            onRequestPermission = onRequestPermission,
            onOpen = { mode -> if (micGranted) vm.open(mode) else onRequestPermission() },
            onPhoto = vm::openPhoto,
            onRecords = vm::openRecords,
            onSettings = vm::openSettings,
            onLanguageA = { lang -> vm.updateSettings { it.copy(languageA = lang) } },
            onLanguageB = { lang -> vm.updateSettings { it.copy(languageB = lang) } },
            onSwap = vm::swapLanguages,
            account = state.account,
            evo = state.evo,
            onEvoAction = vm::onEvoAction,
            onDismissEvo = vm::dismissError,
        )
        Screen.CONVERSATION -> ConversationScreen(
            state = state,
            settings = settings,
            headset = headset,
            vm = vm,
        )
        Screen.PHOTO -> PhotoScreen(state = state, settings = settings, vm = vm)
        Screen.RECORDS -> RecordsScreen(state = state, vm = vm)
        Screen.RECORD_DETAIL -> {
            val record = state.selectedRecord
            if (record != null) RecordDetailScreen(record, vm) else RecordsScreen(state, vm)
        }
        Screen.SETTINGS -> SettingsScreen(
            settings = settings,
            onChange = vm::updateSettings,
            onBack = vm::back,
            testing = state.testing,
            diagnostic = state.diagnostic,
            level = state.level,
            onMicTest = vm::runMicTest,
            onSpeakerTest = vm::runSpeakerTest,
            onVerifyKey = vm::verifyKey,
            account = state.account,
            accountBusy = state.accountBusy,
            accountMessage = state.accountMessage,
            onConnect = { url -> vm.connectServer(url) },
            onDisconnect = vm::disconnectServer,
            onRedeem = vm::redeemCode,
            onRefresh = vm::refreshAccount,
        )
    }
}
