package com.lx862.jcm.mod.data.pids.preset.components;

import com.google.gson.JsonObject;
import com.lx862.jcm.mod.data.KVPair;
import com.lx862.jcm.mod.data.pids.preset.PIDSPresetBase;
import com.lx862.jcm.mod.data.pids.preset.components.base.PIDSComponent;
import com.lx862.jcm.mod.data.pids.preset.components.base.TextComponent;
import org.mtr.core.data.Station;
import net.minecraft.core.Direction;
import com.lx862.jcm.mod.render.GraphicsHolder;
import org.mtr.MTRClient;
import org.mtr.data.IGui;

public class StationNameComponent extends TextComponent {
    public StationNameComponent(double x, double y, double width, double height, KVPair additionalParam) {
        super(x, y, width, height, additionalParam);
    }

    @Override
    public void render(GraphicsHolder graphicsHolder, Direction facing, PIDSPresetBase.PIDSDrawContext context) {
        if(context.pos() == null) {
            drawText(graphicsHolder, facing, "車站|Station");
        } else {
            final Station station = MTRClient.findStation(context.pos());
            if(station == null) {
                drawText(graphicsHolder, facing, IGui.textOrUntitled(""));
            } else {
                drawText(graphicsHolder, facing, IGui.textOrUntitled(station.getName()));
            }
        }
    }

    public static PIDSComponent parseComponent(double x, double y, double width, double height, JsonObject jsonObject) {
        return new StationNameComponent(x, y, width, height, new KVPair(jsonObject));
    }
}
