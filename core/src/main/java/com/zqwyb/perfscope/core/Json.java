package com.zqwyb.perfscope.core;

import java.util.Collection;
import java.util.Map;

/**
 * 极简 JSON 序列化：core 层不引入任何外部依赖，
 * 这样 core 能在没有 MC、没有 Gradle 的环境里被单元测试。
 *
 * 支持类型：Map / Collection / String / Number / Boolean / null。
 */
public final class Json {

    private Json() {
    }

    public static String stringify(Object value) {
        StringBuilder sb = new StringBuilder(256);
        write(sb, value);
        return sb.toString();
    }

    private static void write(StringBuilder sb, Object value) {
        if (value == null) {
            sb.append("null");
        } else if (value instanceof String s) {
            escape(sb, s);
        } else if (value instanceof Boolean b) {
            sb.append(b.booleanValue() ? "true" : "false");
        } else if (value instanceof Number n) {
            double d = n.doubleValue();
            if (Double.isNaN(d) || Double.isInfinite(d)) {
                sb.append("null");
            } else if (n instanceof Integer || n instanceof Long || n instanceof Short || n instanceof Byte) {
                sb.append(n.toString());
            } else {
                sb.append(trim(n.doubleValue()));
            }
        } else if (value instanceof Map<?, ?> map) {
            sb.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> e : map.entrySet()) {
                if (!first) {
                    sb.append(',');
                }
                first = false;
                escape(sb, String.valueOf(e.getKey()));
                sb.append(':');
                write(sb, e.getValue());
            }
            sb.append('}');
        } else if (value instanceof Collection<?> coll) {
            sb.append('[');
            boolean first = true;
            for (Object o : coll) {
                if (!first) {
                    sb.append(',');
                }
                first = false;
                write(sb, o);
            }
            sb.append(']');
        } else {
            escape(sb, String.valueOf(value));
        }
    }

    /** 去掉浮点尾巴上的 0，避免 payload 里出现 0.30000000000000004 这种噪声。 */
    private static String trim(double d) {
        String s = Double.toString(d);
        if (s.indexOf('E') >= 0 || s.indexOf('e') >= 0) {
            return s;
        }
        if (s.endsWith(".0")) {
            return s.substring(0, s.length() - 2);
        }
        return s;
    }

    private static void escape(StringBuilder sb, String s) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                case '\b': sb.append("\\b"); break;
                case '\f': sb.append("\\f"); break;
                default:
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
            }
        }
        sb.append('"');
    }
}
