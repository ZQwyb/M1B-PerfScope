package com.zqwyb.perfscope.mc;

/**
 * McBridge 自测：本地没有 Minecraft，所以重点是**反射失败时必须安全降级**，
 * 而不是抛异常把游戏带崩 —— 这是遥测模组的底线。
 *
 * <p>跑法：
 * <pre>
 *   javac -d out core/src/main/java/com/zqwyb/perfscope/core/*.java \
 *       mc/src/main/java/com/zqwyb/perfscope/mc/*.java \
 *       mc/src/test/java/com/zqwyb/perfscope/mc/McSelfTest.java
 *   java -cp out com.zqwyb.perfscope.mc.McSelfTest
 * </pre>
 */
public final class McSelfTest {

    private static int failures;

    public static void main(String[] args) {
        System.out.println("== 无 MC 环境下必须安全降级 ==");

        ok(McBridge.minecraft() == null, "minecraft() 返回 null（本地没有 MC）");
        ok(McBridge.fps() == -1, "fps() 返回 -1");
        ok(McBridge.frameMs() == -1.0, "frameMs() 返回 -1");
        ok(McBridge.chunksLoaded() == -1, "chunksLoaded() 返回 -1");
        ok(McBridge.entitiesLoaded() == -1, "entitiesLoaded() 返回 -1");
        ok("".equals(McBridge.dimension()), "dimension() 返回空串");
        ok(McBridge.renderDistance() == -1, "renderDistance() 返回 -1");
        ok(McBridge.screenSize() == null, "screenSize() 返回 null");
        ok(!McBridge.shadersOn(), "shadersOn() 返回 false");

        System.out.println();
        System.out.println("== member() 取字段与取方法都要行 ==");
        ok(McBridge.member(null, "x") == null, "member(null, ...) 返回 null");
        ok(McBridge.member("普通对象", "不存在的名字") == null, "取不存在的成员返回 null");

        System.out.println();
        if (failures == 0) {
            System.out.println("McBridge 自测：全部通过");
        } else {
            System.out.println("McBridge 自测：" + failures + " 项失败");
            System.exit(1);
        }
    }

    private static void ok(boolean cond, String msg) {
        if (cond) {
            System.out.println("  PASS  " + msg);
        } else {
            failures++;
            System.out.println("  FAIL  " + msg);
        }
    }
}
