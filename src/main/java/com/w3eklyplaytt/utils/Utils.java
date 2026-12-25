package com.w3eklyplaytt.utils;

import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.md_5.bungee.api.ChatColor;

public class Utils {

    private static final Pattern HEX_PATTERN = Pattern.compile("&?#([a-fA-F0-9]{6})");

    public static String colorize(String msg) {
        if (msg == null) return "";
        Matcher match = HEX_PATTERN.matcher(msg);
        StringBuffer converted = new StringBuffer();
        while (match.find()) {
            String color = String.valueOf(ChatColor.of("#" + match.group(1)));
            match.appendReplacement(converted, Matcher.quoteReplacement(color));
        }
        match.appendTail(converted);
        return ChatColor.translateAlternateColorCodes('&', converted.toString());
    }
}
