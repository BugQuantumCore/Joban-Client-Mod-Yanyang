package com.lx862.jcm.mod.block.entity;

import org.mtr.libraries.it.unimi.dsi.fastutil.longs.LongAVLTreeSet;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.nbt.CompoundTag;

import java.util.ArrayList;
import net.minecraft.world.level.block.Block;

public abstract class PIDSBlockEntity extends JCMBlockEntityBase {
    private final String[] customMessages;
    private final boolean[] rowHidden;
    private boolean hidePlatformNumber;
    private String pidsPresetId;
    private final LongAVLTreeSet platformIds = new LongAVLTreeSet();
    public PIDSBlockEntity(BlockEntityType<?> blockEntityType, BlockPos blockPos, BlockState blockState) {
        super(blockEntityType, blockPos, blockState);
        this.customMessages = new String[getRowAmount()];
        this.rowHidden = new boolean[getRowAmount()];
        this.pidsPresetId = getDefaultPresetId();
    }

    @Override
    public void readNbt(CompoundTag compoundTag) {
        super.readNbt(compoundTag);
        for(int i = 0; i < getRowAmount(); i++) {
            this.customMessages[i] = compoundTag.getString("message" + i);
            this.rowHidden[i] = compoundTag.getBoolean("hide_arrival" + i);
        }

        platformIds.clear();
        final long[] platformIdsArray = compoundTag.getLongArray("platform_ids");
        for(final long platformId : platformIdsArray) {
            platformIds.add(platformId);
        }

        this.hidePlatformNumber = compoundTag.getBoolean("hide_platform_number");
        this.pidsPresetId = compoundTag.getString("preset_id");
    }

    @Override
    public void writeNbt(CompoundTag compoundTag) {
        super.writeNbt(compoundTag);
        for(int i = 0; i < getRowAmount(); i++) {
            String customMessage = this.customMessages[i] == null ? "" : this.customMessages[i];
            boolean rowHidden = this.rowHidden[i];
            compoundTag.putString(("message" + i), customMessage);
            compoundTag.putBoolean(("hide_arrival" + i), rowHidden);
        }

        compoundTag.putLongArray("platform_ids", new ArrayList<>(platformIds));
        compoundTag.putBoolean("hide_platform_number", hidePlatformNumber);
        compoundTag.putString("preset_id", this.pidsPresetId);
    }

    public String[] getCustomMessages() {
        return this.customMessages;
    }

    public LongAVLTreeSet getPlatformIds() {
        return platformIds;
    }

    public boolean[] getRowHidden() {
        return this.rowHidden;
    }

    public boolean platformNumberHidden() {
        return this.hidePlatformNumber;
    }

    public void setData(String[] customMessages, LongAVLTreeSet filteredPlatforms, boolean[] rowHidden, boolean hidePlatformNumber, String pidsPresetId) {
        /* Clamp the copy length and tolerate null arrays: the incoming arrays
           come from a client packet (or an addon) whose row count may exceed
           this PIDS' row amount — an unclamped arraycopy would throw AIOOBE
           on the server thread, and a null one NPE'd there (the 4.0 line
           guarded both). */
        if(customMessages != null) {
            System.arraycopy(customMessages, 0, this.customMessages, 0, Math.min(customMessages.length, this.customMessages.length));
        }
        if(rowHidden != null) {
            System.arraycopy(rowHidden, 0, this.rowHidden, 0, Math.min(rowHidden.length, this.rowHidden.length));
        }
        this.hidePlatformNumber = hidePlatformNumber;
        if(pidsPresetId != null) this.pidsPresetId = pidsPresetId;
        this.platformIds.clear();
        if(filteredPlatforms != null) this.platformIds.addAll(filteredPlatforms);
        this.setChanged();
    }

    public String getPresetId() {
        return pidsPresetId == null || pidsPresetId.isEmpty() ? getDefaultPresetId() : pidsPresetId;
    }

    public abstract String getPIDSType();

    public abstract String getDefaultPresetId();

    public abstract int getRowAmount();

    /**
     * Whether the block entity is associated with a key PIDS Block.<br>
     * Each set of multi-structured PIDS block must only have a single key PIDS block.<br>
     * This can be used for determining if an operation should be done for each set of PIDS.
     * @return true if the PIDS block is a key block, false otherwise.
     */
    public abstract boolean isKeyBlock();
}
