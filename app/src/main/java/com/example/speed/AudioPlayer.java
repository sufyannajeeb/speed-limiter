package com.example.speed;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.net.Uri;
import android.util.Log;

/**
 * Plays the alert sound. Uses the user-selected audio file when available and
 * falls back to the bundled mp3 otherwise.
 */
public final class AudioPlayer {

    private static final String TAG = "AudioPlayer";
    private static MediaPlayer current;

    private AudioPlayer() {
    }

    public static void playAlert(Context context) {
        play(context, AppPrefs.getAudioUri(context));
    }

    /**
     * Plays custom audio when {@code uriString} is not null, otherwise the
     * bundled alert. If custom audio cannot be played the bundled alert is used.
     */
    public static synchronized void play(Context context, String uriString) {
        if (uriString != null && tryPlay(context, uriString)) {
            return;
        }
        tryPlay(context, null);
    }

    /** Stops any alert that is currently playing. */
    public static synchronized void stop() {
        releaseCurrent();
    }

    private static boolean tryPlay(Context context, String uriString) {
        releaseCurrent();
        MediaPlayer player = new MediaPlayer();
        try {
            player.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build());

            if (uriString != null) {
                player.setDataSource(context, Uri.parse(uriString));
            } else {
                AssetFileDescriptor afd = context.getResources()
                        .openRawResourceFd(R.raw.speed_alert);
                try {
                    player.setDataSource(afd.getFileDescriptor(),
                            afd.getStartOffset(), afd.getLength());
                } finally {
                    afd.close();
                }
            }

            player.setOnCompletionListener(mp -> {
                synchronized (AudioPlayer.class) {
                    if (current == mp) {
                        current = null;
                    }
                }
                mp.release();
            });
            player.setOnErrorListener((mp, what, extra) -> {
                Log.w(TAG, "Audio playback error: what=" + what + " extra=" + extra);
                synchronized (AudioPlayer.class) {
                    if (current == mp) {
                        current = null;
                    }
                }
                mp.release();
                return true;
            });

            player.prepare();
            player.start();
            current = player;
            return true;
        } catch (Exception e) {
            Log.w(TAG, "Could not play audio: " + uriString, e);
            player.release();
            return false;
        }
    }

    private static void releaseCurrent() {
        if (current != null) {
            try {
                current.release();
            } catch (Exception ignored) {
                // already released
            }
            current = null;
        }
    }
}
