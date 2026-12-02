package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import meteordevelopment.meteorclient.events.packets.PacketEvent;
import meteordevelopment.meteorclient.settings.EnumSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.systems.config.Config;
import meteordevelopment.meteorclient.systems.modules.Categories;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.network.MeteorExecutor;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.network.protocol.game.ServerboundChatPacket;
import net.minecraft.world.item.Items;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.URLConnection;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class ChatTranslator extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<Lang> yourLanguage = sgGeneral.add(new EnumSetting.Builder<Lang>()
        .name("your-language")
        .description("Language incoming messages are translated into.")
        .defaultValue(Lang.ru)
        .build()
    );

    private final Setting<Lang> outMessages = sgGeneral.add(new EnumSetting.Builder<Lang>()
        .name("out-messages")
        .description("Language your outgoing messages are translated into.")
        .defaultValue(Lang.uk)
        .build()
    );

    private static final Pattern RESULT = Pattern.compile("class=\"result-container\">([^<]*)</div>", Pattern.MULTILINE);
    private static final Pattern NUMERIC_ENTITY = Pattern.compile("&#(x?)([0-9a-fA-F]+);");

    private final List<String> exceptions = List.of("was killed by", "was destroyed by", "has joined a game", "has left the game");

    // the translated message we re-send ourselves, so it isn't translated again
    private volatile String skip;

    public ChatTranslator() {
        super(AddonTemplate.CATEGORY, "chat-translator", "Translates incoming chat and your outgoing messages with Google Translate.");
    }

    @EventHandler
    private void onPacketReceive(PacketEvent.Receive event) {
        if (mc.player == null || mc.level == null) return;
        if (!(event.packet instanceof ClientboundSystemChatPacket packet)) return;
        if (packet.overlay()) return; // skip action bar text

        String message = packet.content().getString();
        for (String s : exceptions) {
            if (message.contains(s)) return;
        }

        String to = yourLanguage.get().code();
        MeteorExecutor.execute(() -> {
            try {
                String translated = translate(message, to);
                if (translated == null) return;

                mc.execute(() -> info("%s", translated));
            } catch (Exception e) {
                e.printStackTrace();
            }
        });
    }

    @EventHandler
    private void onPacketSend(PacketEvent.Send event) {
        if (mc.player == null || mc.level == null) return;
        if (!(event.packet instanceof ServerboundChatPacket packet)) return;

        String message = packet.message();

        if (message.equals(skip)) {
            skip = null;
            return;
        }

        if (mc.player.getMainHandItem().is(Items.FILLED_MAP) || mc.player.getOffhandItem().is(Items.FILLED_MAP)) return;
        if (message.startsWith("/") || message.startsWith(Config.get().prefix.get())) return;

        event.cancel();

        String to = outMessages.get().code();
        MeteorExecutor.execute(() -> {
            try {
                String translated = translate(message, to);
                String out = translated == null ? message : translated;

                skip = out;
                mc.execute(() -> {
                    if (mc.player != null) mc.player.connection.sendChat(out);
                });
            } catch (Exception e) {
                e.printStackTrace();
                skip = message;
                mc.execute(() -> {
                    if (mc.player != null) mc.player.connection.sendChat(message);
                });
            }
        });
    }

    /** Returns the translation, or null if the request or parsing failed. */
    private String translate(String text, String to) {
        StringBuilder response = new StringBuilder();

        try {
            URLConnection connection = URI.create(
                "https://translate.google.com/m?hl=en&sl=auto&tl=" + to + "&ie=UTF-8&prev=_m&q="
                    + URLEncoder.encode(text.trim(), StandardCharsets.UTF_8)
            ).toURL().openConnection();
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(5000);

            try (BufferedReader br = new BufferedReader(new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) response.append(line).append('\n');
            }
        } catch (IOException e) {
            return null;
        }

        Matcher matcher = RESULT.matcher(response);
        if (!matcher.find()) return null;

        String match = matcher.group(1);
        if (match == null || match.isEmpty()) return null;

        return unescapeHtml(match);
    }

    private static String unescapeHtml(String s) {
        Matcher m = NUMERIC_ENTITY.matcher(s);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            int codePoint;
            try {
                codePoint = Integer.parseInt(m.group(2), m.group(1).isEmpty() ? 10 : 16);
            } catch (NumberFormatException e) {
                continue;
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(new String(Character.toChars(codePoint))));
        }
        m.appendTail(sb);

        // &amp; last so "&amp;lt;" doesn't become "<"
        return sb.toString()
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&");
    }

    public enum Lang {
        am, ar, eu, bn, bg, ca, chr, hr, cs, da, nl, en, et, fil, fi, fr, de, el, gu, iw, hi, hu, is, id, it, ja, kn, ko, lv, lt, ms, ml, mr, no, pl, ro, ru, sr, sk, sl, es, sw, sv, ta, te, th, tr, ur, uk, vi, cy, cn;

        /** The code Google expects; "cn" isn't one, Chinese is zh-CN. */
        public String code() {
            return this == cn ? "zh-CN" : name();
        }
    }
}
