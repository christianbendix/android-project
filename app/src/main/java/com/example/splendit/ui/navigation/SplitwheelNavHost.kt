package com.example.splendit.ui.navigation

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.splendit.R
import com.example.splendit.ui.activity.ActivityScreen
import com.example.splendit.ui.addexpense.AddExpenseScreen
import com.example.splendit.ui.components.FadeDivider
import com.example.splendit.ui.components.SwIcon
import com.example.splendit.ui.create.CreateGroupScreen
import com.example.splendit.ui.editgroup.EditGroupScreen
import com.example.splendit.ui.group.GroupScreen
import com.example.splendit.ui.home.HomeScreen
import com.example.splendit.ui.profile.ProfileScreen
import com.example.splendit.ui.theme.Sw

/** Routes are defined once, here, instead of raw strings scattered over the screens. */
object Routes {
    const val HOME = "home"
    const val ACTIVITY = "activity"
    const val ADD_EXPENSE = "addexpense"
    const val PROFILE = "profile"

    /** FR-06: the bottom bar's tabs, in its order: Groups, Activity, Add expense, Profile. */
    val TABS = listOf(HOME, ACTIVITY, ADD_EXPENSE, PROFILE)
    const val CREATE = "create"
    const val ARG_GROUP_ID = "groupId"
    const val ARG_OPEN_EXPENSE = "openExpense"
    const val GROUP = "group/{$ARG_GROUP_ID}?$ARG_OPEN_EXPENSE={$ARG_OPEN_EXPENSE}"
    const val GROUP_INFO = "groupinfo/{$ARG_GROUP_ID}"

    fun group(id: String, openExpense: Boolean = false) = "group/$id?$ARG_OPEN_EXPENSE=$openExpense"
    fun groupInfo(id: String) = "groupinfo/$id"
}

/**
 * The signed-in app. [openGroupId] comes from a tapped notification: the group is opened on top
 * of whatever is showing, then [onGroupOpened] clears the request.
 */
@Composable
fun SplitwheelApp(
    navController: NavHostController = rememberNavController(),
    openGroupId: String? = null,
    onGroupOpened: () -> Unit = {}
) {
    RequestNotificationPermission()
    LaunchedEffect(openGroupId) {
        if (openGroupId != null) {
            navController.navigate(Routes.group(openGroupId)) { launchSingleTop = true }
            onGroupOpened()
        }
    }
    val backStack by navController.currentBackStackEntryAsState()
    val route = backStack?.destination?.route
    val showBottomBar = route in Routes.TABS

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            if (showBottomBar) {
                BottomBar(current = route, onTab = { navController.navigateTab(it) })
            }
        }
    ) { innerPadding ->
        NavHost(navController = navController, startDestination = Routes.HOME) {
            composable(Routes.HOME) {
                HomeScreen(
                    onOpenGroup = { navController.navigate(Routes.group(it)) },
                    onCreateGroup = { navController.navigate(Routes.CREATE) },
                    contentPadding = innerPadding
                )
            }
            composable(Routes.ACTIVITY) {
                ActivityScreen(
                    onOpenGroup = { navController.navigate(Routes.group(it)) },
                    contentPadding = innerPadding
                )
            }
            composable(Routes.ADD_EXPENSE) {
                AddExpenseScreen(
                    onPick = { navController.navigate(Routes.group(it, openExpense = true)) },
                    onCreateGroup = { navController.navigate(Routes.CREATE) },
                    contentPadding = innerPadding
                )
            }
            composable(Routes.PROFILE) { ProfileScreen(contentPadding = innerPadding) }
            composable(Routes.CREATE) {
                CreateGroupScreen(
                    onBack = { navController.popBackStack() },
                    onCreated = { id, addExpense ->
                        // Replace the form with the new group so Back goes home.
                        navController.navigate(Routes.group(id, addExpense)) {
                            popUpTo(Routes.CREATE) { inclusive = true }
                        }
                    }
                )
            }
            composable(
                Routes.GROUP,
                arguments = listOf(
                    navArgument(Routes.ARG_GROUP_ID) { type = NavType.StringType },
                    navArgument(Routes.ARG_OPEN_EXPENSE) {
                        type = NavType.BoolType
                        defaultValue = false
                    }
                )
            ) {
                GroupScreen(
                    onBack = { navController.popBackStack() },
                    onOpenInfo = { navController.navigate(Routes.groupInfo(it)) }
                )
            }
            composable(
                Routes.GROUP_INFO,
                arguments = listOf(navArgument(Routes.ARG_GROUP_ID) { type = NavType.StringType })
            ) {
                EditGroupScreen(
                    onBack = { navController.popBackStack() },
                    onDeleted = { navController.popBackStack(Routes.HOME, inclusive = false) }
                )
            }
        }
    }
}

/** Android 13+ asks before showing notifications; ask once, when the user is signed in. */
@Composable
private fun RequestNotificationPermission() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        val permission = Manifest.permission.POST_NOTIFICATIONS
        if (ContextCompat.checkSelfPermission(context, permission) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            launcher.launch(permission)
        }
    }
}

/** Bottom-bar tabs share one back stack entry each instead of piling up. */
private fun NavHostController.navigateTab(route: String) = navigate(route) {
    popUpTo(Routes.HOME) { saveState = true }
    launchSingleTop = true
    restoreState = true
}

/** For UI tests: a tab of the bottom bar, by its route. */
fun tabTag(route: String) = "tab_$route"

@Composable
private fun BottomBar(current: String?, onTab: (String) -> Unit) {
    val tabs = listOf(
        Triple(Routes.HOME, R.drawable.ic_home, R.string.tab_groups),
        Triple(Routes.ACTIVITY, R.drawable.ic_bell, R.string.activity),
        Triple(Routes.ADD_EXPENSE, R.drawable.ic_plus, R.string.add_expense),
        Triple(Routes.PROFILE, R.drawable.ic_profile, R.string.profile)
    )
    Column(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background)
            .navigationBarsPadding()
    ) {
        FadeDivider()
        Row(
            Modifier
                .fillMaxWidth()
                .selectableGroup()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            tabs.forEach { (route, icon, label) ->
                TabItem(icon, stringResource(label), current == route, route) { onTab(route) }
            }
        }
    }
}

@Composable
private fun TabItem(
    icon: Int,
    label: String,
    selected: Boolean,
    route: String,
    onClick: () -> Unit
) {
    // The active tab is marked by colour, and for TalkBack and tests as selected.
    val color = if (selected) Sw.colors.accent400 else Sw.colors.neutral500
    Column(
        Modifier
            .width(76.dp)
            .selectable(
                selected = selected,
                role = Role.Tab,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .testTag(tabTag(route)),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        SwIcon(icon, size = 24.dp, tint = color)
        Text(label, fontSize = 10.5.sp, color = color, maxLines = 1)
    }
}
