package com.w3eklyplaytt.managers;

import de.maxhenkel.voicechat.api.BukkitVoicechatService;
import de.maxhenkel.voicechat.api.VoicechatApi;
import de.maxhenkel.voicechat.api.VoicechatPlugin;
import de.maxhenkel.voicechat.api.events.EventRegistration;
import de.maxhenkel.voicechat.api.events.MicrophonePacketEvent;
import de.maxhenkel.voicechat.api.opus.OpusDecoder;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.SourceDataLine;
import javax.sound.sampled.AudioFileFormat;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/** Local-only, short-window voice moderation using Simple Voice Chat and whisper.cpp. */
public final class VoiceChatModerationManager implements Listener, VoicechatPlugin, AutoCloseable {
    private static final Pattern SLUR = Pattern.compile("\\b(?:n+i+g+g+[ae]+r?|n+i+g+g+[ae]+s)\\b", Pattern.CASE_INSENSITIVE);
    private final JavaPlugin plugin;
    private final FileConfiguration config;
    private final Map<UUID, AudioState> audio = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastAlert = new ConcurrentHashMap<>();
    private final ExecutorService transcriber = Executors.newFixedThreadPool(2, task -> {
        Thread thread = new Thread(task, "OgDonutCore-voice-moderation");
        thread.setDaemon(true);
        return thread;
    });
    private final int sampleRate;
    private final int chunkSeconds;
    private volatile boolean active;
    private volatile Predicate<UUID> muteCheck = ignored -> false;

    public VoiceChatModerationManager(JavaPlugin plugin) {
        this.plugin = plugin;
        plugin.saveResource("voice-moderation.yml", false);
        this.config = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(
                plugin.getDataFolder().toPath().resolve("voice-moderation.yml").toFile());
        this.sampleRate = Math.max(8000, config.getInt("whisper.sample-rate", 48000));
        this.chunkSeconds = Math.max(2, Math.min(10, config.getInt("whisper.chunk-seconds", 4)));
        Path model = plugin.getDataFolder().toPath().resolve(config.getString("whisper.model", "models/ggml-base.en.bin"));
        this.active = config.getBoolean("enabled", true);
        if (active && !Files.isRegularFile(model)) {
            active = false;
            plugin.getLogger().warning("Voice moderation is off: local Whisper model is missing at " + model.toAbsolutePath());
        }
        Bukkit.getPluginManager().registerEvents(this, plugin);
        BukkitVoicechatService service = Bukkit.getServicesManager().load(BukkitVoicechatService.class);
        if (service == null) {
            active = false;
            plugin.getLogger().warning("Simple Voice Chat service was not found; voice moderation is disabled.");
        } else {
            service.registerPlugin(this);
            plugin.getLogger().info(active
                    ? "Local voice moderation connected to Simple Voice Chat."
                    : "Simple Voice Chat connected; voice moderation is disabled until Whisper is configured.");
        }
    }

    @Override public String getPluginId() { return "ogdonutcore_voice_moderation"; }

    public void setMuteCheck(Predicate<UUID> muteCheck) {
        this.muteCheck = muteCheck == null ? ignored -> false : muteCheck;
    }

    @Override public void initialize(VoicechatApi api) { }

    @Override public void registerEvents(EventRegistration registration) {
        registration.registerEvent(MicrophonePacketEvent.class, this::onVoicePacket);
    }

    private void onVoicePacket(MicrophonePacketEvent event) {
        if (event.getSenderConnection() == null || event.getSenderConnection().getPlayer() == null) return;
        UUID id = event.getSenderConnection().getPlayer().getUuid();
        if (muteCheck.test(id)) {
            if (event.isCancellable()) event.cancel();
            return;
        }
        if (!active) return;
        AudioState state = audio.computeIfAbsent(id, ignored -> new AudioState(event.getVoicechat().createDecoder()));
        byte[] encoded = event.getPacket().getOpusEncodedData();
        if (encoded == null || encoded.length == 0) return;
        byte[] chunk = null;
        synchronized (state) {
            try {
                short[] samples = state.decoder.decode(encoded);
                for (short sample : samples) {
                    state.pcm.write(sample & 0xff);
                    state.pcm.write((sample >>> 8) & 0xff);
                }
                if (state.pcm.size() >= sampleRate * chunkSeconds * 2) {
                    chunk = state.pcm.toByteArray();
                    state.pcm.reset();
                    int overlapBytes = Math.min(chunk.length, sampleRate * 2 / 2);
                    state.pcm.write(chunk, chunk.length - overlapBytes, overlapBytes);
                }
            } catch (RuntimeException exception) {
                plugin.getLogger().fine("Could not decode a voice packet: " + exception.getMessage());
            }
        }
        if (chunk != null) {
            byte[] completedChunk = chunk;
            transcriber.execute(() -> transcribe(id, completedChunk));
        }
    }

    private void transcribe(UUID playerId, byte[] pcm) {
        Path wav = null;
        Path base = null;
        try {
            Path tempDir = plugin.getDataFolder().toPath().resolve("voice-temp");
            Files.createDirectories(tempDir);
            wav = Files.createTempFile(tempDir, "speech-", ".wav");
            base = Files.createTempFile(tempDir, "text-", "");
            Files.deleteIfExists(base);
            writeWav(wav, pcm);
            Path model = plugin.getDataFolder().toPath().resolve(config.getString("whisper.model", "models/ggml-base.en.bin"));
            String executable = config.getString("whisper.executable", "whisper-cli");
            Process process = new ProcessBuilder(executable, "-m", model.toString(), "-f", wav.toString(), "-otxt", "-of", base.toString(), "-nt")
                    .redirectError(ProcessBuilder.Redirect.DISCARD).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            boolean finished = process.waitFor(Math.max(5, config.getInt("whisper.timeout-seconds", 20)), TimeUnit.SECONDS);
            if (!finished) { process.destroyForcibly(); return; }
            Path transcript = Path.of(base + ".txt");
            if (process.exitValue() != 0 || !Files.isRegularFile(transcript)) return;
            String text = Files.readString(transcript, StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
            if (SLUR.matcher(text).find()) alertStaff(playerId);
        } catch (IOException exception) {
            plugin.getLogger().warning("Local Whisper transcription failed: " + exception.getMessage());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        } finally {
            delete(wav);
            delete(base);
            if (base != null) delete(Path.of(base + ".txt"));
        }
    }

    private void writeWav(Path output, byte[] pcm) throws IOException {
        int dataLength = pcm.length;
        try (DataOutputStream out = new DataOutputStream(Files.newOutputStream(output))) {
            out.writeBytes("RIFF"); writeIntLE(out, 36 + dataLength); out.writeBytes("WAVE");
            out.writeBytes("fmt "); writeIntLE(out, 16); writeShortLE(out, 1); writeShortLE(out, 1);
            writeIntLE(out, sampleRate); writeIntLE(out, sampleRate * 2); writeShortLE(out, 2); writeShortLE(out, 16);
            out.writeBytes("data"); writeIntLE(out, dataLength); out.write(pcm);
        }
    }

    private void alertStaff(UUID id) {
        long now = System.currentTimeMillis();
        Long previous = lastAlert.put(id, now);
        if (previous != null && now - previous < 15_000) return;
        Bukkit.getScheduler().runTask(plugin, () -> {
            Player player = Bukkit.getPlayer(id);
            String name = player == null ? Bukkit.getOfflinePlayer(id).getName() : player.getName();
            if (name == null) name = id.toString();
            String message = config.getString("staff-alert", "&c[Voice Mod] &fPossible prohibited speech by &e%player%&f.").replace("%player%", name);
            String permission = config.getString("staff-permission", "ogdonutcore.voice.alert");
            for (Player staff : Bukkit.getOnlinePlayers()) if (staff.hasPermission(permission)) staff.sendMessage(color(message));
            plugin.getLogger().warning("Voice moderation flagged possible prohibited speech from " + name + ". Review manually.");
        });
    }

    @EventHandler public void onJoin(PlayerJoinEvent event) {
        if (!active) return;
        String notice = config.getString("notice", "");
        if (!notice.isBlank()) event.getPlayer().sendMessage(color(notice));
    }

    @EventHandler public void onQuit(PlayerQuitEvent event) {
        AudioState state = audio.remove(event.getPlayer().getUniqueId());
        if (state != null) synchronized (state) { state.decoder.close(); state.pcm.reset(); }
        lastAlert.remove(event.getPlayer().getUniqueId());
    }

    private String color(String text) { return org.bukkit.ChatColor.translateAlternateColorCodes('&', text); }
    private static void writeIntLE(DataOutputStream out, int value) throws IOException { out.writeByte(value); out.writeByte(value >>> 8); out.writeByte(value >>> 16); out.writeByte(value >>> 24); }
    private static void writeShortLE(DataOutputStream out, int value) throws IOException { out.writeByte(value); out.writeByte(value >>> 8); }
    private static void delete(Path path) { if (path != null) try { Files.deleteIfExists(path); } catch (IOException ignored) { } }

    @Override public void close() {
        active = false;
        audio.values().forEach(state -> { synchronized (state) { if (!state.decoder.isClosed()) state.decoder.close(); state.pcm.reset(); } });
        audio.clear();
        transcriber.shutdownNow();
    }

    private static final class AudioState {
        private final OpusDecoder decoder;
        private final ByteArrayOutputStream pcm = new ByteArrayOutputStream();
        private AudioState(OpusDecoder decoder) { this.decoder = decoder; }
    }
}
