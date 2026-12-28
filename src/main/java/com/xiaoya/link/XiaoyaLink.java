package com.xiaoya.link;

import com.mojang.logging.LogUtils;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import org.slf4j.Logger;

@Mod(XiaoyaLink.MODID)
public class XiaoyaLink {

    public static final String MODID = "xiaoya_link";
    public static final Logger LOGGER = LogUtils.getLogger();

    private static BridgeConfig config = new BridgeConfig();
    private static HttpBridge bridge = new HttpBridge(config);

    public XiaoyaLink(IEventBus modEventBus, ModContainer modContainer) {
        config = BridgeConfig.load();
        bridge = new HttpBridge(config);
        LOGGER.info("[xiaoya] loaded, astrbot = {}", config.astrbotUrl);

        NeoForge.EVENT_BUS.addListener(this::onServerStarted);
        NeoForge.EVENT_BUS.addListener(this::onServerStopping);
        NeoForge.EVENT_BUS.addListener(bridge::onTick);
        NeoForge.EVENT_BUS.addListener(ChatSync::onChat);
        NeoForge.EVENT_BUS.addListener(ChatSync::onLogin);
        NeoForge.EVENT_BUS.addListener(ChatSync::onLogout);
        NeoForge.EVENT_BUS.addListener(ChatSync::onDeath);
    }

    private void onServerStarted(ServerStartedEvent event) {
        bridge.start(event.getServer());
    }

    private void onServerStopping(ServerStoppingEvent event) {
        bridge.shutdown();
    }

    public static BridgeConfig config() {
        return config;
    }

    public static HttpBridge bridge() {
        return bridge;
    }
}
