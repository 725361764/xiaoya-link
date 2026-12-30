package com.xiaoya.link.core;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 各 MC 版本 / 加载器的适配层。
 * 核心代码（HTTP 桥、配置、词典、物品、背包、地图、登录验证）只依赖这一个接口，
 * 加一个新版本 = 写一个 Platform 实现 + 一个 @Mod 入口，核心一行不用改。
 */
public interface Platform {

    String loaderName();

    String mcVersion();

    boolean serverRunning();

    int maxPlayers();

    List<PlayerRef> players();

    long gameTime();

    void execute(Runnable task);

    String runCommand(String command, String who);

    void chatToGame(String name, String text);

    void broadcast(String text);

    void kickPlayer(String playerName, String message);

    List<ItemRef> items();

    List<EnchantRef> enchants();

    /** 服务端世界目录（通常是 <运行目录>/world），取不到返回 null */
    default Path worldDir() {
        return null;
    }

    /** 读玩家背包；需要在服务端线程调用。默认空实现 */
    default List<SlotRef> inventory(String playerName) {
        return new ArrayList<SlotRef>();
    }

    final class PlayerRef {
        public final String name;
        public final String uuid;
        /** 维度（例如 minecraft:overworld），离线或未知时为空 */
        public String dim = "";
        public double x = 0;
        public double y = 0;
        public double z = 0;
        public float yaw = 0;

        public PlayerRef(String name, String uuid) {
            this.name = name;
            this.uuid = uuid;
        }
    }

    final class ItemRef {
        public final String id;
        public final String desc;
        public final String descId;

        public ItemRef(String id, String desc, String descId) {
            this.id = id;
            this.desc = desc;
            this.descId = descId;
        }
    }

    final class EnchantRef {
        public final String id;
        public final int maxLevel;

        public EnchantRef(String id, int maxLevel) {
            this.id = id;
            this.maxLevel = maxLevel;
        }
    }

    /** 一个物品堆（含它内部装的东西） */
    final class StackRef {
        public String id = "";
        public int count = 0;
        public String desc = "";
        public String descId = "";
        public int damage = 0;
        public int maxDamage = 0;
        public List<String> enchants = new ArrayList<String>();
        /** 容器类物品（背包、潜影盒等）里装的东西 */
        public List<StackRef> contents = new ArrayList<StackRef>();
    }

    /** 背包里的一个格子 */
    final class SlotRef {
        public String group = "main";
        public String label = "";
        public int index = 0;
        public StackRef stack;
    }
}
