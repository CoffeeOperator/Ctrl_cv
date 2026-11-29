package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import com.sedmelluq.discord.lavaplayer.format.AudioPlayerInputStream;
import com.sedmelluq.discord.lavaplayer.format.StandardAudioDataFormats;
import com.sedmelluq.discord.lavaplayer.player.*;
import com.sedmelluq.discord.lavaplayer.player.event.AudioEventAdapter;
import com.sedmelluq.discord.lavaplayer.source.soundcloud.SoundCloudAudioSourceManager;
import com.sedmelluq.discord.lavaplayer.tools.FriendlyException;
import com.sedmelluq.discord.lavaplayer.track.AudioTrack;
import com.sedmelluq.discord.lavaplayer.track.AudioTrackEndReason;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.misc.Keybind;

import javax.sound.sampled.*;
import java.util.ArrayList;
import java.util.List;

public class SoundCloudPlayer extends Module {
    public enum Source { Url, Saved }

    private AudioPlayerManager manager;
    private volatile AudioPlayer player;
    private SourceDataLine line;
    private Thread thread;
    private final List<AudioTrack> queue = new ArrayList<>();
    private int index;

    private final SettingGroup sg = settings.getDefaultGroup();

    private final Setting<Source> source = sg.add(new EnumSetting.Builder<Source>()
        .name("source")
        .description("Play the URL below or all saved URLs.")
        .defaultValue(Source.Url)
        .build());

    private final Setting<String> url = sg.add(new StringSetting.Builder()
        .name("url")
        .description("SoundCloud track or playlist URL.")
        .defaultValue("")
        .build());

    private final Setting<List<String>> saved = sg.add(new StringListSetting.Builder()
        .name("saved-urls")
        .description("Saved track URLs.")
        .defaultValue(new ArrayList<>())
        .build());

    private final Setting<Integer> volume = sg.add(new IntSetting.Builder()
        .name("volume")
        .description("Playback volume.")
        .defaultValue(40)
        .range(0, 100)
        .sliderRange(0, 100)
        .onChanged(v -> { if (this.player != null) this.player.setVolume(v); })
        .build());

    private final Setting<Boolean> repeat = sg.add(new BoolSetting.Builder()
        .name("repeat")
        .description("Replays the current track when it ends.")
        .defaultValue(false)
        .build());

    private final Setting<Keybind> previousKey = sg.add(new KeybindSetting.Builder()
        .name("previous-key")
        .description("Restarts the track, or goes back if pressed within 3 seconds.")
        .defaultValue(Keybind.none())
        .action(this::previous)
        .build());

    private final Setting<Keybind> nextKey = sg.add(new KeybindSetting.Builder()
        .name("next-key")
        .description("Skips to the next track.")
        .defaultValue(Keybind.none())
        .action(this::next)
        .build());

    private final Setting<Keybind> saveKey = sg.add(new KeybindSetting.Builder()
        .name("save-key")
        .description("Saves the current track URL.")
        .defaultValue(Keybind.none())
        .action(this::saveCurrent)
        .build());

    public SoundCloudPlayer() {
        super(AddonTemplate.CATEGORY, "soundcloud-player", "Plays SoundCloud tracks.");
    }

    public String status() {
        AudioTrack t = current();
        return t == null ? null : t.getInfo().title + " " + fmt(t.getPosition()) + "/" + fmt(t.getDuration());
    }

    public String artwork() {
        AudioTrack t = current();
        return t == null || t.getInfo().artworkUrl == null ? null
            : t.getInfo().artworkUrl.replace("-large", "-t300x300");
    }

    private AudioTrack current() {
        AudioPlayer p = player;
        return p == null ? null : p.getPlayingTrack();
    }

    private static String fmt(long ms) {
        long s = ms / 1000;
        return "%d:%02d".formatted(s / 60, s % 60);
    }

    private synchronized void play(int i) {
        if (queue.isEmpty() || player == null) return;
        index = Math.floorMod(i, queue.size());
        player.playTrack(queue.get(index).makeClone());
    }

    public synchronized void next() {
        play(index + 1);
    }

    public synchronized void previous() {
        AudioTrack t = current();
        if (t != null && t.getPosition() > 3000) t.setPosition(0);
        else play(index - 1);
    }

    private void saveCurrent() {
        AudioTrack t = current();
        if (t == null) return;
        String u = t.getInfo().uri;
        if (saved.get().contains(u)) return;
        saved.get().add(u);
        info("Saved: " + t.getInfo().title);
    }

    private synchronized void add(List<AudioTrack> tracks) {
        boolean first = queue.isEmpty();
        queue.addAll(tracks);
        if (first) play(0);
    }

    private void load(String u) {
        manager.loadItem(u, new FunctionalResultHandler(
            t -> add(List.of(t)),
            list -> add(list.getTracks()),
            () -> mc.execute(() -> error("No track found: " + u)),
            e -> mc.execute(() -> error("Load failed: " + e.getMessage()))
        ));
    }

    @Override
    public void onActivate() {
        boolean empty = source.get() == Source.Url ? url.get().isBlank() : saved.get().isEmpty();
        if (empty) {
            error("Nothing to play.");
            toggle();
            return;
        }

        try {
            queue.clear();
            index = 0;
            manager = new DefaultAudioPlayerManager();
            manager.getConfiguration().setOutputFormat(StandardAudioDataFormats.COMMON_PCM_S16_BE);
            manager.registerSourceManager(SoundCloudAudioSourceManager.createDefault());
            player = manager.createPlayer();
            player.setVolume(volume.get());
            player.addListener(new AudioEventAdapter() {
                @Override
                public void onTrackEnd(AudioPlayer p, AudioTrack t, AudioTrackEndReason r) {
                    if (r != AudioTrackEndReason.FINISHED) return;
                    if (repeat.get()) play(index);
                    else if (index + 1 < queue.size()) play(index + 1);
                }

                @Override
                public void onTrackException(AudioPlayer p, AudioTrack t, FriendlyException e) {
                    mc.execute(() -> error("Playback failed: " + e.getMessage()));
                }
            });

            if (source.get() == Source.Saved) new ArrayList<>(saved.get()).forEach(this::load);
            else load(url.get());

            thread = new Thread(this::pump, "SoundCloudPlayer");
            thread.setDaemon(true);
            thread.start();
        } catch (Throwable t) {
            error("Failed to start: " + t);
            toggle();
        }
    }

    private void pump() {
        try {
            var format = manager.getConfiguration().getOutputFormat();
            AudioInputStream stream = AudioPlayerInputStream.createStream(player, format, 10000L, false);
            line = (SourceDataLine) AudioSystem.getLine(new DataLine.Info(SourceDataLine.class, stream.getFormat()));
            line.open(stream.getFormat());
            line.start();
            byte[] buf = new byte[format.maximumChunkSize()];
            int n;
            while (!Thread.currentThread().isInterrupted() && (n = stream.read(buf)) >= 0) line.write(buf, 0, n);
        } catch (Exception e) {
            String m = e.getMessage();
            mc.execute(() -> error("Audio error: " + m));
        }
    }

    @Override
    public void onDeactivate() {
        if (thread != null) thread.interrupt();
        if (line != null) line.close();
        if (player != null) player.destroy();
        if (manager != null) manager.shutdown();
        queue.clear();
        thread = null; line = null; player = null; manager = null;
    }
}
