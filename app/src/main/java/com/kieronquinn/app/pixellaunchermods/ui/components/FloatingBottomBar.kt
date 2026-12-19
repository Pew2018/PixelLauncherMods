package com.kieronquinn.app.pixellaunchermods.ui.components

import android.content.res.Configuration
import androidx.annotation.DrawableRes
import androidx.annotation.IdRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ShortNavigationBar
import androidx.compose.material3.ShortNavigationBarArrangement
import androidx.compose.material3.ShortNavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.navigation.FloatingWindow
import androidx.navigation.NavController
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hierarchy
import com.google.android.material.color.DynamicColors
import com.kieronquinn.app.pixellaunchermods.R

private val FloatingBarHorizontalMargin = 16.dp
private val FloatingBarBottomMargin = 16.dp
private val FloatingBarElevation = 6.dp
private val FloatingBarShape = RoundedCornerShape(percent = 50)

private val PlmTypography: Typography = Typography().let { base ->
    base.copy(
        labelMedium = base.labelMedium.copy(
            fontFamily = FontFamily(Font(R.font.google_sans_text_medium, FontWeight.Medium)),
            fontWeight = FontWeight.Medium
        )
    )
}

data class BottomBarDestination(
    @param:IdRes val destinationId: Int,
    @param:StringRes val labelRes: Int,
    @param:DrawableRes val iconRes: Int
)

val bottomBarDestinations: List<BottomBarDestination> = listOf(
    BottomBarDestination(R.id.nav_graph_apps, R.string.menu_bottom_nav_apps, R.drawable.ic_nav_apps),
    BottomBarDestination(
        R.id.nav_graph_shortcuts,
        R.string.menu_bottom_nav_shortcuts,
        R.drawable.ic_nav_shortcuts
    ),
    BottomBarDestination(R.id.nav_graph_tweaks, R.string.menu_bottom_nav_tweaks, R.drawable.ic_nav_tweaks),
    BottomBarDestination(
        R.id.nav_graph_options,
        R.string.menu_bottom_nav_options,
        R.drawable.ic_nav_options
    )
)

/**
 * Resolves which bottom bar destination should be highlighted for a destination hierarchy.
 *
 * Mirrors [androidx.navigation.ui.NavigationUI]'s highlighting rules: a tab is selected when its
 * id appears anywhere in the current destination's hierarchy. When the current destination is not
 * inside any tab graph (for example the update screen), the previous selection is kept.
 */
fun resolveSelectedDestination(
    currentSelectedId: Int?,
    destinationHierarchyIds: Collection<Int>,
    destinations: List<BottomBarDestination>
): Int? {
    val match = destinations.firstOrNull { destination ->
        destinationHierarchyIds.any { it == destination.destinationId }
    }
    return match?.destinationId ?: currentSelectedId
}

internal fun resolveInitialSelectedDestination(
    destinationHierarchyIds: Collection<Int>,
    destinations: List<BottomBarDestination> = bottomBarDestinations
): Int {
    return resolveSelectedDestination(null, destinationHierarchyIds, destinations)
        ?: destinations.first().destinationId
}

private fun initialSelectedDestination(navController: NavController): Int {
    val hierarchyIds = navController.currentDestination
        ?.hierarchy
        ?.map { it.id }
        ?.toList()
        .orEmpty()
    return resolveInitialSelectedDestination(hierarchyIds)
}

@Composable
fun PlmComposeTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val colorScheme = remember(context, darkTheme) {
        if (DynamicColors.isDynamicColorAvailable()) {
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        } else {
            if (darkTheme) darkColorScheme() else lightColorScheme()
        }
    }
    MaterialTheme(
        colorScheme = colorScheme,
        typography = PlmTypography,
        content = content
    )
}

/**
 * Stateless Material 3 Expressive floating bottom bar. The official [ShortNavigationBar] is a
 * docked bar by default (no shape, system bar insets applied inside the surface), so it is wrapped
 * here with outer navigation bar insets, margins, a pill clip and a soft elevation to float it
 * above the content.
 */
@Composable
fun FloatingNavigationBar(
    selectedDestinationId: Int,
    onDestinationSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
    destinations: List<BottomBarDestination> = bottomBarDestinations
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = FloatingBarHorizontalMargin)
            .padding(bottom = FloatingBarBottomMargin)
    ) {
        ShortNavigationBar(
            modifier = Modifier
                .fillMaxWidth()
                .shadow(elevation = FloatingBarElevation, shape = FloatingBarShape, clip = false)
                .clip(FloatingBarShape),
            windowInsets = WindowInsets(0),
            arrangement = ShortNavigationBarArrangement.EqualWeight
        ) {
            destinations.forEach { destination ->
                ShortNavigationBarItem(
                    selected = selectedDestinationId == destination.destinationId,
                    onClick = { onDestinationSelected(destination.destinationId) },
                    icon = {
                        Icon(
                            painter = painterResource(destination.iconRes),
                            contentDescription = null
                        )
                    },
                    label = {
                        Text(text = stringResource(destination.labelRes))
                    }
                )
            }
        }
    }
}

/**
 * Hosts [FloatingNavigationBar] and keeps its selection in sync with [navController].
 */
@Composable
fun NavControllerFloatingNavigationBar(
    navController: NavController,
    onDestinationSelected: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedDestinationId by rememberSaveable {
        mutableStateOf(initialSelectedDestination(navController))
    }
    DisposableEffect(navController) {
        val listener = NavController.OnDestinationChangedListener { _, destination, _ ->
            if (destination !is FloatingWindow) {
                val hierarchyIds = destination.hierarchyIds()
                val resolved = resolveSelectedDestination(
                    selectedDestinationId,
                    hierarchyIds,
                    bottomBarDestinations
                )
                if (resolved != null) {
                    selectedDestinationId = resolved
                }
            }
        }
        navController.addOnDestinationChangedListener(listener)
        onDispose {
            navController.removeOnDestinationChangedListener(listener)
        }
    }
    FloatingNavigationBar(
        selectedDestinationId = selectedDestinationId,
        onDestinationSelected = onDestinationSelected,
        modifier = modifier
    )
}

private fun NavDestination.hierarchyIds(): List<Int> = hierarchy.map { it.id }.toList()

@Preview(name = "Light", showBackground = true)
@Preview(name = "Dark", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun FloatingNavigationBarPreview() {
    val darkTheme = isSystemInDarkTheme()
    MaterialTheme(
        colorScheme = if (darkTheme) darkColorScheme() else lightColorScheme(),
        typography = PlmTypography
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.background)
        ) {
            FloatingNavigationBar(
                selectedDestinationId = R.id.nav_graph_shortcuts,
                onDestinationSelected = {}
            )
        }
    }
}
