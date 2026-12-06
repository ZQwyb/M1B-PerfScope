package com.zqwyb.perfscope.core;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 极简扁平 JSON 解析器（只支持 string 层的 key-value）。
 *
 * <p>core 模块刻意不引入 Gson/Jackson 依赖：这样它能被放进任何加载器
 * （Fabric / Forge / NeoForge / 未来别的）而不必处理依赖冲突，
 * 也能在纯 JVM 里单测。</p>
 */
final class MiniJson {

    private MiniJson() {
    }

    static Map<String, String> parseFlat(String json) {
        Map<String, String> out = new LinkedHashMap<>();
        if (json == null) {
            return out;
        }
        int i = 0;
        int n = json.length();
        while (i < n) {
            int k = json.indexOf('"', i);
            if (k < 0) {
                break;
            }
            Str key = readString(json, k);
            if (key == null) {
                break;
            }
            int colon = json.indexOf(':', key.endIndex);
            if (colon < 0) {
                break;
            }
            int v = skipWs(json, colon + 1);
            if (v >= n) {
                break;
            }
            char c = json.charAt(v);
            if (c == '"') {
                Str s = readString(json, v);
                if (s == null) {
                    break;
                }
                out.put(key.value, s.value);
                i = s.endIndex;
            } else if (c == '{' || c == '[') {
                int close = skipContainer(json, v);
                if (close < 0) {
                    break;
                }
                out.put(key.value, json.substring(v, close + 1));
                i = close + 1;
            } else {
                int e = v;
                while (e < n && json.charAt(e) != ',' && json.charAt(e) != '}' && json.charAt(e) != '\n') {
                    e++;
                }
                out.put(key.value, json.substring(v, e).trim());
                i = e;
            }
        }
        return out;
    }

    private static int skipWs(String s, int i) {
        while (i < s.length() && Character.isWhitespace(s.charAt(i))) {
            i++;
        }
        return i;
    }

    private static int skipContainer(String s, int start) {
        char open = s.charAt(start);
        char close = open == '{' ? '}' : ']';
        int depth = 0;
        boolean inStr = false;
        boolean esc = false;
        for (int i = start; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inStr) {
                if (esc) {
                    esc = false;
                } else if (c == '\\') {
                    esc = true;
                } else if (c == '"') {
                    inStr = false;
                }
                continue;
            }
            if (c == '"') {
                inStr = true;
            } else if (c == open) {
                depth++;
            } else if (c == close) {
                depth--;
                if (depth == 0) {
                    return i;
                }
            }
        }
        return -1;
    }

    /** 读一个 JSON 字符串（不含引号），返回内容与结束位置。 */
    private static Str readString(String s, int startQuote) {
        StringBuilder sb = new StringBuilder();
        int i = startQuote + 1;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char n = s.charAt(i + 1);
                switch (n) {
                    case 'n': sb.append('\n'); break;
                    case 't': sb.append('\t'); break;
                    case 'r': sb.append('\r'); break;
                    case 'b': sb.append('\b'); break;
                    case 'f': sb.append('\f'); break;
                    case 'u':
                        if (i + 5 < s.length()) {
                            try {
                                sb.append((char) Integer.parseInt(s.substring(i + 2, i + 6), 16));
                                i += 4;
                            } catch (NumberFormatException e) {
                                sb.append('?');
                            }
                        }
                        break;
                    default: sb.append(n);
                }
                i += 2;
                continue;
            }
            if (c == '"') {
                return new Str(sb.toString(), i + 1);
            }
            sb.append(c);
            i++;
        }
        return null;
    }

    private static final class Str {
        final String value;
        final int endIndex;

        Str(String value, int endIndex) {
            this.value = value;
            this.endIndex = endIndex;
        }
    }
}
