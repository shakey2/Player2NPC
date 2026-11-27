package com.goodbird.player2npc.client.gui.telemetry;

import com.goodbird.player2npc.client.gui.Player2NpcUiTheme;
import com.goodbird.player2npc.client.gui.UiLayoutRect;
import com.player2.playerengine.telemetry.TelemetryClientApi.DataItemView;
import com.player2.playerengine.telemetry.TelemetryClientApi.ExportResult;
import com.player2.playerengine.telemetry.consent.TelemetryCategory;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import net.minecraft.Util;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentUtils;

/**
 * "View collected data": a read-only table of the outbox, sent and local items and any pending deletion request,
 * with "Open folder" and "Export a readable copy". What has already reached the services can only be deleted from
 * the game, not downloaded (plan 14.2 item 3), so the table lists only what this computer holds.
 */
public final class TelemetryDataScreen extends TelemetryDialogScreen {
    private static final String KEY = "screen.player2npc.ui.telemetry.";
    /** Column starts and widths as fractions of the column width (date, kind, size, categories, state). */
    private static final double[] COLUMN_START = {0.0, 0.25, 0.45, 0.58, 0.82};
    private static final double[] COLUMN_END = {0.24, 0.44, 0.57, 0.81, 1.0};

    private List<DataItemView> items = List.of();
    private boolean itemsStale = true;
    private Component exportMessage;
    private boolean exporting;

    public TelemetryDataScreen(Screen parent) {
        super(Component.translatable(KEY + "data.title"), parent);
    }

    @Override
    protected void onEngineChanged() {
        itemsStale = true;
        super.onEngineChanged();
    }

    @Override
    protected void buildContent(TelemetryLayout l) {
        if (itemsStale) {
            items = TelemetryUiState.listCollectedData();
            itemsStale = false;
        }
        if (items.isEmpty()) {
            l.paragraph(Component.translatable(KEY + "data.empty"), Player2NpcUiTheme.TEXT_MUTED);
        } else {
            int[] xs = new int[COLUMN_START.length];
            int[] widths = new int[COLUMN_START.length];
            for (int i = 0; i < xs.length; i++) {
                xs[i] = (int) Math.round(COLUMN_START[i] * l.width());
                widths[i] = (int) Math.round((COLUMN_END[i] - COLUMN_START[i]) * l.width()) - 4;
            }
            l.row(xs, widths, new Component[] {
                    Component.translatable(KEY + "data.column.date"),
                    Component.translatable(KEY + "data.column.kind"),
                    Component.translatable(KEY + "data.column.size"),
                    Component.translatable(KEY + "data.column.categories"),
                    Component.translatable(KEY + "data.column.state")}, Player2NpcUiTheme.TEXT);
            for (DataItemView item : items) {
                l.row(xs, widths, new Component[] {
                        Component.empty().append(TelemetryUiState.formatDateTime(item.createdAt())),
                        Component.translatable(KEY + "data.kind." + item.kind().name().toLowerCase(Locale.ROOT)),
                        Component.translatable(KEY + "data.size", String.format(Locale.ROOT, "%.1f", item.bytes() / 1024.0)),
                        categories(item),
                        Component.translatable(KEY + "data.state." + item.state().name().toLowerCase(Locale.ROOT))},
                        Player2NpcUiTheme.TEXT_MUTED);
            }
        }
        if (exportMessage != null) {
            l.gap(4);
            l.paragraph(exportMessage, Player2NpcUiTheme.TEXT_MUTED);
        }
    }

    private static Component categories(DataItemView item) {
        List<Component> titles = item.categories().stream()
                .filter(TelemetryUiState.VISIBLE_CATEGORIES::contains)
                .sorted()
                .map(TelemetryDataScreen::title)
                .collect(Collectors.toList());
        return ComponentUtils.formatList(titles, ComponentUtils.DEFAULT_NO_STYLE_SEPARATOR);
    }

    private static Component title(TelemetryCategory category) {
        return Component.translatable(KEY + "category." + category.name().toLowerCase(Locale.ROOT) + ".title");
    }

    @Override
    protected void addFooter(UiLayoutRect footer) {
        addRenderableWidget(footerButton(footer, 0, 3, Component.translatable(KEY + "data.open_folder"), false,
                () -> openFolder(TelemetryUiState.dataFolder())));
        var export = footerButton(footer, 1, 3, Component.translatable(KEY + "data.export"), false, this::exportCopy);
        export.active = !exporting;
        addRenderableWidget(export);
        addRenderableWidget(footerButton(footer, 2, 3, CommonComponents.GUI_DONE, true, this::onClose));
    }

    private void exportCopy() {
        if (exporting) {
            return;
        }
        exporting = true;
        rebuildWidgets();
        TelemetryUiState.whenDone(TelemetryUiState.exportReadableCopy(), (result, failure) -> {
            exporting = false;
            if (!ownsDisplay()) {
                return;
            }
            exportMessage = TelemetryUiState.exportMessage(result, failure != null);
            openExportFolder(result);
            rebuildWidgets();
        });
    }

    /** 1.20.1 has {@code Util.OS.openFile(File)} only; 1.21.1 opens a {@link Path} (documented divergence, plan 24). */
    static void openFolder(Path folder) {
        if (folder != null) {
            Util.getPlatform().openFile(folder.toFile());
        }
    }

    static void openExportFolder(ExportResult result) {
        if (result != null && result.ok()) {
            openFolder(result.folder());
        }
    }
}
