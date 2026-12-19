package com.kieronquinn.app.pixellaunchermods.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FloatingBottomBarTest {

    private val apps = BottomBarDestination(1, 101, 201)
    private val shortcuts = BottomBarDestination(2, 102, 202)
    private val tweaks = BottomBarDestination(3, 103, 203)
    private val options = BottomBarDestination(4, 104, 204)
    private val destinations = listOf(apps, shortcuts, tweaks, options)

    @Test
    fun `bottom bar exposes four distinct destinations`() {
        assertEquals(4, bottomBarDestinations.size)
        assertEquals(4, bottomBarDestinations.map { it.destinationId }.toSet().size)
        assertEquals(4, bottomBarDestinations.map { it.labelRes }.toSet().size)
        assertEquals(4, bottomBarDestinations.map { it.iconRes }.toSet().size)
    }

    @Test
    fun `selects tab whose graph is the current destination`() {
        val selected = resolveSelectedDestination(
            currentSelectedId = apps.destinationId,
            destinationHierarchyIds = listOf(shortcuts.destinationId),
            destinations = destinations
        )
        assertEquals(shortcuts.destinationId, selected)
    }

    @Test
    fun `selects parent tab for a nested destination`() {
        val nestedDestinationId = 900
        val selected = resolveSelectedDestination(
            currentSelectedId = apps.destinationId,
            destinationHierarchyIds = listOf(
                nestedDestinationId,
                tweaks.destinationId,
                /* nav_graph_main */ 800
            ),
            destinations = destinations
        )
        assertEquals(tweaks.destinationId, selected)
    }

    @Test
    fun `keeps previous selection when destination is not in any tab graph`() {
        val selected = resolveSelectedDestination(
            currentSelectedId = options.destinationId,
            destinationHierarchyIds = listOf(
                /* settingsUpdateFragment */ 950,
                /* nav_graph_main */ 800
            ),
            destinations = destinations
        )
        assertEquals(options.destinationId, selected)
    }

    @Test
    fun `returns null when nothing is selected and destination is not in a tab graph`() {
        val selected = resolveSelectedDestination(
            currentSelectedId = null,
            destinationHierarchyIds = listOf(950, 800),
            destinations = destinations
        )
        assertNull(selected)
    }

    @Test
    fun `initial selection falls back to first destination for unknown hierarchy`() {
        assertEquals(
            apps.destinationId,
            resolveInitialSelectedDestination(listOf(950, 800), destinations)
        )
        assertEquals(
            apps.destinationId,
            resolveInitialSelectedDestination(emptyList(), destinations)
        )
    }

    @Test
    fun `initial selection resolves restored nested destination`() {
        assertEquals(
            options.destinationId,
            resolveInitialSelectedDestination(
                listOf(960, options.destinationId, 800),
                destinations
            )
        )
    }
}
