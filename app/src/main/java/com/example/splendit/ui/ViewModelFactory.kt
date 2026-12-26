package com.example.splendit.ui

import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewmodel.CreationExtras
import com.example.splendit.SplenditApplication
import com.example.splendit.auth.AuthRepository
import com.example.splendit.data.GroupRepository
import com.example.splendit.data.NotificationSettingsStore
import com.example.splendit.data.SeenSpins

/** Lets each ViewModel's Factory pull the shared repositories out of the Application. */
val CreationExtras.groupRepository: GroupRepository
    get() = (this[APPLICATION_KEY] as SplenditApplication).container.groupRepository

val CreationExtras.authRepository: AuthRepository
    get() = (this[APPLICATION_KEY] as SplenditApplication).container.authRepository

val CreationExtras.seenSpins: SeenSpins
    get() = (this[APPLICATION_KEY] as SplenditApplication).container.seenSpins

val CreationExtras.notificationSettings: NotificationSettingsStore
    get() = (this[APPLICATION_KEY] as SplenditApplication).container.notificationSettings
