package com.xiaoya.link.core;

import java.util.List;

/**
 * 各 MC 版本 / 加载器的适配层。
 *
 * 核心代码（HTTP 桥、配置、词典、物品接口、登录验证）只依赖这一个接口，
 * 加一个新版本 = 写一个 Platform 实现 + 一个 @Mod 入口，核心一行不用改。
 */
public interface Platform {

    /** 例如 mc1.21.1-neoforge */
    String loaderName();

    /** 例如 1.21.1 */
    String mcVersion();

    boolean serverRunning();

    int maxPlayers();

    List<PlayerRef> players();

    /** world.getGameTime()，取不到返回 -1 */
    long gameTime();

    /** 把任务丢到服务端主线程执行 */
    void execute(Runnable task);

    /** 以 OP 身份执行指令并收集输出；调用方保证已在服务端线程 */
    String runCommand(String command, String who);

    /** 群消息进游戏（[QQ] 昵称: 内容） */
    void chatToGame(String name, String text);

    /** 全服公告 */
    void broadcast(String text);

    /** 断开指定玩家（登录验证不过时用） */
    void kickPlayer(String playerName, String message);

    List<ItemRef> items();

    List<EnchantRef> enchants();

    final class PlayerRef {
        public final String name;
        public final String uuid;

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
}
