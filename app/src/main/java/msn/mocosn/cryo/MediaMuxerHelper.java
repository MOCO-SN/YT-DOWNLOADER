package msn.mocosn.cryo;

import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.util.Log;

import com.arthenica.ffmpegkit.FFmpegKit;
import com.arthenica.ffmpegkit.FFmpegSession;
import com.arthenica.ffmpegkit.ReturnCode;

import java.io.File;
import java.nio.ByteBuffer;

/**
 * Reliable video/audio muxing and audio conversion helper.
 * Uses FFmpegKit with argument arrays (avoiding quote-escaping issues) and
 * falls back to Android's native MediaExtractor + MediaMuxer when possible,
 * always verifying that the resulting MP4 actually contains an audio track.
 */
public final class MediaMuxerHelper {

    private static final String TAG = "MediaMuxerHelper";

    private MediaMuxerHelper() {}

    public static boolean hasAudioTrack(String filePath) {
        return hasTrackWithPrefix(filePath, "audio/");
    }

    public static boolean hasVideoTrack(String filePath) {
        return hasTrackWithPrefix(filePath, "video/");
    }

    private static boolean hasTrackWithPrefix(String filePath, String mimePrefix) {
        if (filePath == null || filePath.isEmpty()) return false;
        File f = new File(filePath);
        if (!f.exists() || f.length() == 0) return false;

        MediaExtractor extractor = new MediaExtractor();
        try {
            extractor.setDataSource(filePath);
            int count = extractor.getTrackCount();
            for (int i = 0; i < count; i++) {
                MediaFormat format = extractor.getTrackFormat(i);
                String mime = format.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith(mimePrefix)) {
                    return true;
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Track inspection failed for " + filePath + ": " + e.getMessage());
        } finally {
            try {
                extractor.release();
            } catch (Exception ignored) {}
        }
        return false;
    }

    public static boolean mergeVideoAndAudio(String videoPath, String audioPath, String outputPath) {
        if (videoPath == null || audioPath == null || outputPath == null) {
            return false;
        }
        File vFile = new File(videoPath);
        File aFile = new File(audioPath);
        if (!vFile.exists() || !aFile.exists()) {
            return false;
        }

        deleteIfExists(outputPath);

        // 1. Try FFmpegKit stream copy first when audio is already AAC/M4A/MP4
        String lowerAudio = audioPath.toLowerCase();
        boolean audioLikelyAac = lowerAudio.endsWith(".m4a")
                || lowerAudio.endsWith(".aac")
                || lowerAudio.endsWith(".mp4");

        if (audioLikelyAac) {
            String[] copyArgs = new String[]{
                    "-y",
                    "-i", videoPath,
                    "-i", audioPath,
                    "-map", "0:v:0",
                    "-map", "1:a:0",
                    "-c:v", "copy",
                    "-c:a", "copy",
                    "-movflags", "+faststart",
                    "-shortest",
                    outputPath
            };
            if (runFfmpegAndVerify(copyArgs, outputPath, true)) {
                return true;
            }
            deleteIfExists(outputPath);
        }

        // 2. Transcode audio to AAC (handles Opus/WebM/Vorbis audio streams)
        String[] aacArgs = new String[]{
                "-y",
                "-i", videoPath,
                "-i", audioPath,
                "-map", "0:v:0",
                "-map", "1:a:0",
                "-c:v", "copy",
                "-c:a", "aac",
                "-b:a", "192k",
                "-movflags", "+faststart",
                "-shortest",
                outputPath
        };
        if (runFfmpegAndVerify(aacArgs, outputPath, true)) {
            return true;
        }
        deleteIfExists(outputPath);

        // 3. Fallback: native Android MediaMuxer (works for MP4/H.264/HEVC + M4A/AAC)
        if (muxWithMediaMuxer(videoPath, audioPath, outputPath) && hasAudioTrack(outputPath)) {
            return true;
        }
        deleteIfExists(outputPath);
        return false;
    }

    public static boolean convertToMp3(String inputPath, String outputPath, String bitrate) {
        if (inputPath == null || outputPath == null) return false;
        File inFile = new File(inputPath);
        if (!inFile.exists()) return false;

        deleteIfExists(outputPath);
        String safeBitrate = (bitrate != null && !bitrate.trim().isEmpty()) ? bitrate.trim() : "192k";

        String[] args = new String[]{
                "-y",
                "-i", inputPath,
                "-vn",
                "-b:a", safeBitrate,
                outputPath
        };
        return runFfmpegAndVerify(args, outputPath, false);
    }

    private static boolean runFfmpegAndVerify(String[] args, String outputPath, boolean requireAudio) {
        try {
            FFmpegSession session = FFmpegKit.executeWithArguments(args);
            ReturnCode ret = session.getReturnCode();
            File outFile = new File(outputPath);
            boolean outExists = outFile.exists() && outFile.length() > 1000;

            if (ReturnCode.isSuccess(ret) && outExists) {
                if (!requireAudio || hasAudioTrack(outputPath)) {
                    return true;
                }
                Log.w(TAG, "FFmpeg succeeded but output lacked an audio track: " + outputPath);
            } else {
                Log.w(TAG, "FFmpeg failed (rc=" + ret + "): " + session.getLogsAsString());
            }
        } catch (Throwable t) {
            Log.e(TAG, "FFmpegKit execution error", t);
        }
        return false;
    }

    private static boolean muxWithMediaMuxer(String videoPath, String audioPath, String outputPath) {
        MediaExtractor videoExtractor = new MediaExtractor();
        MediaExtractor audioExtractor = new MediaExtractor();
        MediaMuxer muxer = null;
        boolean started = false;

        try {
            videoExtractor.setDataSource(videoPath);
            audioExtractor.setDataSource(audioPath);

            int videoSrcTrack = selectTrack(videoExtractor, "video/");
            int audioSrcTrack = selectTrack(audioExtractor, "audio/");
            if (videoSrcTrack < 0 || audioSrcTrack < 0) {
                return false;
            }

            videoExtractor.selectTrack(videoSrcTrack);
            audioExtractor.selectTrack(audioSrcTrack);

            MediaFormat videoFormat = videoExtractor.getTrackFormat(videoSrcTrack);
            MediaFormat audioFormat = audioExtractor.getTrackFormat(audioSrcTrack);

            muxer = new MediaMuxer(outputPath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int muxVideoTrack = muxer.addTrack(videoFormat);
            int muxAudioTrack = muxer.addTrack(audioFormat);
            muxer.start();
            started = true;

            int bufferSize = Math.max(
                    getMaxInputSize(videoFormat, 1024 * 1024),
                    getMaxInputSize(audioFormat, 256 * 1024)
            );
            ByteBuffer buffer = ByteBuffer.allocate(bufferSize);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();

            copySamples(videoExtractor, muxer, muxVideoTrack, buffer, info);
            copySamples(audioExtractor, muxer, muxAudioTrack, buffer, info);

            return new File(outputPath).length() > 1000;
        } catch (Exception e) {
            Log.w(TAG, "MediaMuxer fallback failed: " + e.getMessage());
            return false;
        } finally {
            if (muxer != null) {
                try {
                    if (started) {
                        muxer.stop();
                    }
                } catch (Exception ignored) {}
                try {
                    muxer.release();
                } catch (Exception ignored) {}
            }
            try { videoExtractor.release(); } catch (Exception ignored) {}
            try { audioExtractor.release(); } catch (Exception ignored) {}
        }
    }

    private static int selectTrack(MediaExtractor extractor, String mimePrefix) {
        int count = extractor.getTrackCount();
        for (int i = 0; i < count; i++) {
            MediaFormat format = extractor.getTrackFormat(i);
            String mime = format.getString(MediaFormat.KEY_MIME);
            if (mime != null && mime.startsWith(mimePrefix)) {
                return i;
            }
        }
        return -1;
    }

    private static int getMaxInputSize(MediaFormat format, int fallback) {
        try {
            if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                int size = format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE);
                if (size > 0) return size;
            }
        } catch (Exception ignored) {}
        return fallback;
    }

    private static void copySamples(
            MediaExtractor extractor,
            MediaMuxer muxer,
            int muxTrackIndex,
            ByteBuffer buffer,
            MediaCodec.BufferInfo info
    ) {
        while (true) {
            buffer.clear();
            int sampleSize = extractor.readSampleData(buffer, 0);
            if (sampleSize < 0) {
                break;
            }
            info.offset = 0;
            info.size = sampleSize;
            info.presentationTimeUs = Math.max(0L, extractor.getSampleTime());
            info.flags = mapSampleFlags(extractor.getSampleFlags());
            muxer.writeSampleData(muxTrackIndex, buffer, info);
            extractor.advance();
        }
    }

    private static int mapSampleFlags(int extractorFlags) {
        int flags = 0;
        if ((extractorFlags & MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
            flags |= MediaCodec.BUFFER_FLAG_KEY_FRAME;
        }
        if ((extractorFlags & MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME) != 0) {
            flags |= MediaCodec.BUFFER_FLAG_PARTIAL_FRAME;
        }
        return flags;
    }

    private static void deleteIfExists(String path) {
        try {
            File f = new File(path);
            if (f.exists()) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        } catch (Exception ignored) {}
    }
}
