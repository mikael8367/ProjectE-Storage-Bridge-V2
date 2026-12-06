package com.mikael8367.projectestoragebridge.coremod;

import java.util.Map;

import net.minecraftforge.fml.relauncher.IFMLLoadingPlugin;

@IFMLLoadingPlugin.Name("ProjectE Storage Bridge")
@IFMLLoadingPlugin.MCVersion("1.12.2")
@IFMLLoadingPlugin.SortingIndex(1001)
@IFMLLoadingPlugin.TransformerExclusions({
    "com.mikael8367.projectestoragebridge.coremod"
})
public final class ProjectEStorageBridgeLoadingPlugin implements IFMLLoadingPlugin {

    @Override
    public String[] getASMTransformerClass() {
        // Fail-closed: never attach conversion hooks to third-party classes.
        return new String[0];
    }

    @Override
    public String getModContainerClass() {
        return null;
    }

    @Override
    public String getSetupClass() {
        return null;
    }

    @Override
    public void injectData(Map<String, Object> data) {
        // No early game state is required by this transformer.
    }

    @Override
    public String getAccessTransformerClass() {
        return null;
    }
}
