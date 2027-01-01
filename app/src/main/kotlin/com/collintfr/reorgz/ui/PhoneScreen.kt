package com.collintfr.reorgz.ui

import android.content.Context
import androidx.compose.runtime.Composable
import com.collintfr.reorgz.PhoneGraph

/** The parts that only the phone has. */
val Ui.phone: PhoneGraph get() = graph as PhoneGraph
val Ui.context: Context get() = phone.app

/** The screens that only the phone has. */
@Composable
fun PhoneScreen(place: Place) = when (place) {
    Place.Settings -> SettingsScreen()
    Place.ReminderSetup -> ReminderScreen()
    Place.ThoughtySetup -> ThoughtySetupScreen()
    is Place.SignIn -> SignInScreen(place.program)
    Place.ScanServer -> ScanServerScreen()
    Place.StopWays -> StopWaysScreen()
    is Place.Learn -> LearnScreen(place.code)
    Place.PickFolder -> FolderScreen()
    Place.Setup -> SetupScreen()
    Place.Updates -> UpdateScreen()
    else -> error("No screen for $place")
}
