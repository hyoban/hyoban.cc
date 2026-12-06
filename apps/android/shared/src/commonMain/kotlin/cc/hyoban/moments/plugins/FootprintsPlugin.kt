package cc.hyoban.moments.plugins

import androidx.compose.runtime.Composable
import cc.hyoban.moments.AppContainer
import cc.hyoban.moments.data.spec.Module
import cc.hyoban.moments.footprints.FOOTPRINTS_DATABASE
import cc.hyoban.moments.res.Res
import cc.hyoban.moments.res.footprints_title
import cc.hyoban.moments.ui.Atlas
import cc.hyoban.moments.ui.FootprintSettings
import cc.hyoban.moments.ui.design.AppIcons
import androidx.compose.runtime.remember
import cc.hyoban.moments.footprints.ActivityClue
import cc.hyoban.moments.footprints.Footprints
import cc.hyoban.moments.footprints.TravelClues
import cc.hyoban.moments.ui.footprints.FootprintsOnMap
import cc.hyoban.moments.footprints.TravelMode
import cc.hyoban.moments.ui.map.AtlasFootprintLine
import cc.hyoban.moments.ui.map.AtlasFootprintMode
import cc.hyoban.moments.ui.map.AtlasFootprints
import cc.hyoban.moments.ui.map.AtlasFootprintsOnMap
import cc.hyoban.moments.ui.map.LayerSlot
import cc.hyoban.moments.ui.map.MapLayer
import cc.hyoban.moments.ui.map.MapOverlayActions
import cc.hyoban.moments.ui.map.TimedLayer

/**
 * 足迹: the phone's GPS track, recorded in the background and never published; drawn over the
 * map, with its panel, on every device that has them (the Mac's from the phone's backup).
 */
object FootprintsPlugin : Plugin, MapOverlay {
    override val module = Module.FOOTPRINTS
    val icon = AppIcons.Footprints

    override fun Contributions.contribute() {
        add(Points.modules, ModuleCard(Module.FOOTPRINTS, Res.string.footprints_title, icon))
        // The phone's footprints and its connection reminders go into its WebDAV backup, never anywhere else.
        add(Points.kept, KeptFiles(databases = listOf(FOOTPRINTS_DATABASE), files = listOf(CONNECTION_REMINDERS_FILE, COMPANION_CONNECTIONS_FILE)))
        add(Points.pages, object : PageSet {
            override fun owns(route: Any) = route == FootprintSettings
            override fun routeOf(link: AppLink): Any? = when (link.host) {
                "footprints" -> Atlas
                "footprint-settings" -> FootprintSettings
                else -> null
            }
        })
        provide(Services.dayTracks) { it.footprints }
        add(Points.mapLayers, MapLayers { settings, footprints ->
            if (!footprints) null else LayerSlot.AFTER_PHOTOS to
                MapLayer(Res.string.footprints_title, icon, settings.mapFootprints, "layer_footprints", TimedLayer.TRACK) {
                    settings.mapFootprints = !settings.mapFootprints
                }
        })
        add(Points.mapOverlays, this@FootprintsPlugin)
        add(Points.travelClues, TravelClues(order = 20) { container, from, to -> ActivityClue(container.footprints.activities(from, to)) })
    }

    // The chosen time's track and its panel, drawn on the atlas as the shared map takes them.
    @Composable
    override fun Overlay(
        container: AppContainer,
        actions: MapOverlayActions,
        content: @Composable (AtlasFootprintsOnMap?) -> Unit,
    ) = FootprintsOnMap(container, { actions.navigate(FootprintSettings) }, actions.writeAt, actions.openStop) { state ->
        val drawing = remember(state.drawing) {
            AtlasFootprints(
                lines = state.drawing.lines.map { (mode, points) ->
                    AtlasFootprintLine(
                        mode = when (mode) {
                            TravelMode.WALK -> AtlasFootprintMode.WALK
                            TravelMode.CYCLE -> AtlasFootprintMode.CYCLE
                            TravelMode.DRIVE -> AtlasFootprintMode.DRIVE
                        },
                        points = points,
                    )
                },
                ends = state.drawing.ends,
                stays = state.drawing.stays,
                tail = state.drawing.tail,
                bridges = state.drawing.bridges,
            )
        }
        content(AtlasFootprintsOnMap(
            drawing.copy(focus = state.focus), state.frame, state.frameRequested, state.onFramed, state.open, state.recording, state.openStay,
            looking = state.looking, stopLooking = state.stopLooking, days = state.days, trips = state.trips,
        ))
    }
}

/** The footprints the pages read, whichever device's footprints plugin gives them, on or off. */
val AppContainer.footprints: Footprints get() = Plugins.registry.own(Services.footprints, this)
