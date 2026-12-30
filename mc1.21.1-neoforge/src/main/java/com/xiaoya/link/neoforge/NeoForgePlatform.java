package com.xiaoya.link.neoforge;

import com.xiaoya.link.core.BackpackData;
import com.xiaoya.link.core.Core;
import com.xiaoya.link.core.Log;
import com.xiaoya.link.core.Platform;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** NeoForge 1.21.1 的适配层 */
public final class NeoForgePlatform implements Platform {

    private volatile MinecraftServer server;

    void setServer(MinecraftServer s) {
        this.server = s;
    }

    public String loaderName() {
        return "mc1.21.1-neoforge";
    }

    public String mcVersion() {
        return "1.21.1";
    }

    public boolean serverRunning() {
        return server != null;
    }

    public int maxPlayers() {
        MinecraftServer s = server;
        return s == null ? 0 : s.getPlayerList().getMaxPlayers();
    }

    public List<PlayerRef> players() {
        List<PlayerRef> out = new ArrayList<PlayerRef>();
        MinecraftServer s = server;
        if (s == null) {
            return out;
        }
        for (ServerPlayer p : s.getPlayerList().getPlayers()) {
            PlayerRef r = new PlayerRef(p.getGameProfile().getName(), p.getStringUUID());
            try {
                r.dim = p.level().dimension().location().toString();
                r.x = p.getX();
                r.y = p.getY();
                r.z = p.getZ();
                r.yaw = p.getYRot();
            } catch (Throwable ignored) {
            }
            out.add(r);
        }
        return out;
    }

    public java.nio.file.Path worldDir() {
        MinecraftServer s = server;
        if (s == null) {
            return null;
        }
        try {
            return s.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT);
        } catch (Throwable t) {
            return null;
        }
    }

    public List<SlotRef> inventory(String playerName) {
        MinecraftServer s = server;
        if (s == null) {
            return null;
        }
        ServerPlayer p = s.getPlayerList().getPlayerByName(playerName);
        if (p == null) {
            return null;
        }
        List<SlotRef> out = new ArrayList<SlotRef>();
        net.minecraft.world.entity.player.Inventory inv = p.getInventory();
        for (int i = 0; i < 9 && i < inv.items.size(); i++) {
            add(out, "hotbar", "快捷栏 " + (i + 1), i, inv.items.get(i));
        }
        for (int i = 9; i < 36 && i < inv.items.size(); i++) {
            add(out, "main", "背包 " + (i - 8), i, inv.items.get(i));
        }
        for (int i = 0; i < inv.armor.size(); i++) {
            add(out, "armor", armorName(i), i, inv.armor.get(i));
        }
        for (int i = 0; i < inv.offhand.size(); i++) {
            add(out, "offhand", "副手", i, inv.offhand.get(i));
        }
        try {
            addCurios(out, p);
        } catch (Throwable t) {
            Log.debug("读 Curios 失败：" + t, null);
        }
        return out;
    }

    private static String armorName(int i) {
        switch (i) {
            case 0:
                return "靴子";
            case 1:
                return "护腿";
            case 2:
                return "胸甲";
            case 3:
                return "头盔";
            default:
                return "护甲 " + (i + 1);
        }
    }

    private static void add(List<SlotRef> out, String group, String label, int index,
                            net.minecraft.world.item.ItemStack stack) {
        SlotRef s = new SlotRef();
        s.group = group;
        s.label = label;
        s.index = index;
        s.stack = toStack(stack, 0);
        out.add(s);
    }

    private static StackRef toStack(net.minecraft.world.item.ItemStack stack, int depth) {
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        StackRef r = new StackRef();
        try {
            r.id = String.valueOf(BuiltInRegistries.ITEM.getKey(stack.getItem()));
            r.count = stack.getCount();
            r.desc = stack.getHoverName().getString();
            r.descId = stack.getItem().getDescriptionId();
            if (stack.isDamageableItem()) {
                r.damage = stack.getDamageValue();
                r.maxDamage = stack.getMaxDamage();
            }
        } catch (Throwable t) {
            return r;
        }
        if (depth < 2) {
            try {
                collectContents(stack, r, depth);
            } catch (Throwable ignored) {
            }
        }
        return r;
    }

    /** 通用做法：把物品里所有「一堆 ItemStack」类型的组件都当成内部物品；精妙背包再补一刀 */
    private static void collectContents(net.minecraft.world.item.ItemStack stack, StackRef r, int depth) {
        try {
            for (Object comp : (Iterable<?>) stack.getComponents()) {
                Object v;
                try {
                    v = comp.getClass().getMethod("value").invoke(comp);
                } catch (Throwable ignored) {
                    continue;
                }
                if (v instanceof List) {
                    for (Object o : (List<?>) v) {
                        if (o instanceof net.minecraft.world.item.ItemStack) {
                            StackRef c = toStack((net.minecraft.world.item.ItemStack) o, depth + 1);
                            if (c != null && c.count > 0) {
                                r.contents.add(c);
                            }
                        }
                    }
                } else if (v instanceof net.minecraft.world.item.ItemStack) {
                    StackRef c = toStack((net.minecraft.world.item.ItemStack) v, depth + 1);
                    if (c != null && c.count > 0) {
                        r.contents.add(c);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        if (r.id != null && r.id.startsWith("sophisticatedbackpacks:") && r.contents.isEmpty()) {
            String uuid = backpackUuid(stack);
            if (uuid != null) {
                List<StackRef> bag = new ArrayList<StackRef>();
                java.nio.file.Path wd = Core.platform() == null ? null : Core.platform().worldDir();
                BackpackData.collect(wd, uuid, bag);
                for (StackRef c : bag) {
                    if (c.id != null && c.id.endsWith("_upgrade")) {
                        continue;
                    }
                    r.contents.add(c);
                }
            }
        }
    }

    private static String backpackUuid(net.minecraft.world.item.ItemStack stack) {
        try {
            java.lang.reflect.Method m = Class.forName("net.p3pp3rf1y.sophisticatedbackpacks.backpack.BackpackItem")
                    .getMethod("getContentsUuid", net.minecraft.world.item.ItemStack.class);
            Object v = m.invoke(null, stack);
            if (v != null) {
                return String.valueOf(v);
            }
        } catch (Throwable ignored) {
        }
        try {
            Object item = stack.getItem();
            java.lang.reflect.Method m = item.getClass().getMethod("getContentsUuid",
                    net.minecraft.world.item.ItemStack.class);
            Object v = m.invoke(item, stack);
            if (v != null) {
                return String.valueOf(v);
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** Curios 饰品栅（反射，没装就跳过） */
    private void addCurios(List<SlotRef> out, ServerPlayer p) throws Exception {
        Class<?> api = Class.forName("top.theillusivec4.curios.api.CuriosApi");
        Object res = api.getMethod("getCuriosInventory", net.minecraft.world.entity.LivingEntity.class)
                .invoke(null, p);
        Object handler = unwrap(res);
        if (handler == null) {
            return;
        }
        Object curiosObj = handler.getClass().getMethod("getCurios").invoke(handler);
        if (!(curiosObj instanceof Map)) {
            return;
        }
        for (Object e : ((Map<?, ?>) curiosObj).entrySet()) {
            Map.Entry<?, ?> entry = (Map.Entry<?, ?>) e;
            String slotId = String.valueOf(entry.getKey());
            Object stacksHandler = entry.getValue();
            if (stacksHandler == null) {
                continue;
            }
            Object stacks = stacksHandler.getClass().getMethod("getStacks").invoke(stacksHandler);
            if (stacks == null) {
                continue;
            }
            int slots = ((Number) stacks.getClass().getMethod("getSlots").invoke(stacks)).intValue();
            java.lang.reflect.Method get = stacks.getClass().getMethod("getStackInSlot", int.class);
            for (int i = 0; i < slots; i++) {
                Object st = get.invoke(stacks, i);
                if (st instanceof net.minecraft.world.item.ItemStack) {
                    add(out, "curios", "饰品 " + slotId + " " + (i + 1), i,
                            (net.minecraft.world.item.ItemStack) st);
                }
            }
        }
    }

    private static Object unwrap(Object o) throws Exception {
        if (o == null) {
            return null;
        }
        if (o instanceof java.util.Optional) {
            java.util.Optional<?> opt = (java.util.Optional<?>) o;
            return opt.isPresent() ? opt.get() : null;
        }
        if (o.getClass().getName().contains("LazyOptional")) {
            Object resolved = o.getClass().getMethod("resolve").invoke(o);
            return unwrap(resolved);
        }
        return o;
    }

    public long gameTime() {
        MinecraftServer s = server;
        if (s == null) {
            return -1L;
        }
        try {
            return s.overworld().getGameTime();
        } catch (Throwable t) {
            return -1L;
        }
    }

    public void execute(Runnable task) {
        MinecraftServer s = server;
        if (s != null) {
            s.execute(task);
        }
    }

    public String runCommand(String command, String who) {
        MinecraftServer s = server;
        if (s == null) {
            return "服务端未就绪";
        }
        String cmd = command == null ? "" : command.trim();
        if (cmd.startsWith("/")) {
            cmd = cmd.substring(1);
        }
        if (cmd.isEmpty()) {
            return "空指令";
        }
        String name = "QQ-" + (who == null ? "" : who);
        Recorder recorder = new Recorder();
        CommandSourceStack stack = new CommandSourceStack(
                recorder,
                Vec3.ZERO,
                Vec2.ZERO,
                s.overworld(),
                4,
                name,
                Component.literal(name),
                s,
                null
        );
        try {
            s.getCommands().performPrefixedCommand(stack, cmd);
        } catch (Throwable t) {
            return "执行出错：" + t.getMessage();
        }
        StringBuilder sb = new StringBuilder();
        for (String line : recorder.lines) {
            if (line == null || line.trim().isEmpty()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(line);
            if (sb.length() > 1200) {
                sb.append("\n…");
                break;
            }
        }
        return sb.length() == 0 ? ("✅ 已执行：/" + cmd) : sb.toString();
    }

    public void chatToGame(String name, String text) {
        MinecraftServer s = server;
        if (s == null) {
            return;
        }
        String body = text == null ? "" : text;
        if (body.length() > 256) {
            body = body.substring(0, 256) + "…";
        }
        Component c = Component.literal("[QQ] ").withStyle(ChatFormatting.AQUA)
                .append(Component.literal((name == null ? "" : name) + ": ").withStyle(ChatFormatting.YELLOW))
                .append(Component.literal(body).withStyle(ChatFormatting.WHITE));
        s.getPlayerList().broadcastSystemMessage(c, false);
    }

    public void broadcast(String text) {
        MinecraftServer s = server;
        if (s == null) {
            return;
        }
        Component c = Component.literal("[群公告] ").withStyle(ChatFormatting.GOLD)
                .append(Component.literal(text == null ? "" : text).withStyle(ChatFormatting.YELLOW));
        s.getPlayerList().broadcastSystemMessage(c, false);
    }

    public void kickPlayer(String playerName, String message) {
        MinecraftServer s = server;
        if (s == null) {
            return;
        }
        ServerPlayer p = s.getPlayerList().getPlayerByName(playerName);
        if (p == null) {
            return;
        }
        p.connection.disconnect(Component.literal(message == null ? "" : message));
    }

    public List<ItemRef> items() {
        List<ItemRef> out = new ArrayList<ItemRef>(16000);
        for (ResourceLocation key : BuiltInRegistries.ITEM.keySet()) {
            String id = key.toString();
            String desc = id;
            String descId = null;
            try {
                Item item = BuiltInRegistries.ITEM.get(key);
                if (item != null) {
                    desc = item.getDescription().getString();
                    descId = item.getDescriptionId();
                }
            } catch (Throwable ignored) {
            }
            out.add(new ItemRef(id, desc, descId));
        }
        return out;
    }

    public List<EnchantRef> enchants() {
        List<EnchantRef> out = new ArrayList<EnchantRef>();
        MinecraftServer s = server;
        if (s == null) {
            return out;
        }
        try {
            net.minecraft.core.Registry<Enchantment> registry = s.registryAccess().registryOrThrow(Registries.ENCHANTMENT);
            for (ResourceLocation key : registry.keySet()) {
                int max = 5;
                try {
                    Enchantment e = registry.get(key);
                    if (e != null) {
                        max = e.getMaxLevel();
                    }
                } catch (Throwable ignored) {
                }
                out.add(new EnchantRef(key.toString(), max));
            }
        } catch (Throwable t) {
            Log.warn("读取附魔注册表失败：" + t);
        }
        return out;
    }

    /** 只负责收集指令输出 */
    static final class Recorder implements CommandSource {

        final List<String> lines = new ArrayList<String>();

        public void sendSystemMessage(Component component) {
            if (component != null) {
                lines.add(component.getString());
            }
        }

        public boolean acceptsSuccess() {
            return true;
        }

        public boolean acceptsFailure() {
            return true;
        }

        public boolean shouldInformAdmins() {
            return false;
        }
    }
}
