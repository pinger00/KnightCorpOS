#include <errno.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <time.h>

#include <libfreenect.h>
#include <libfreenect_sync.h>

static int write_rgb_ppm(const char *path, const uint8_t *rgb, int width, int height) {
    FILE *fp = fopen(path, "wb");
    if (!fp) return -1;
    fprintf(fp, "P6\n%d %d\n255\n", width, height);
    size_t n = fwrite(rgb, 1, (size_t)width * height * 3, fp);
    fclose(fp);
    return n == (size_t)width * height * 3 ? 0 : -1;
}

static int write_depth_pgm(const char *path, const uint16_t *depth, int width, int height, int *valid, int *near_px) {
    FILE *fp = fopen(path, "wb");
    if (!fp) return -1;
    fprintf(fp, "P5\n%d %d\n255\n", width, height);
    int v = 0;
    int near_count = 0;
    for (int i = 0; i < width * height; i++) {
        uint16_t d = depth[i];
        uint8_t out = 0;
        if (d > 0 && d < 2047) {
            v++;
            if (d < 900) near_count++;
            int scaled = 255 - (int)((d * 255U) / 2047U);
            if (scaled < 0) scaled = 0;
            if (scaled > 255) scaled = 255;
            out = (uint8_t)scaled;
        }
        if (fwrite(&out, 1, 1, fp) != 1) {
            fclose(fp);
            return -1;
        }
    }
    fclose(fp);
    if (valid) *valid = v;
    if (near_px) *near_px = near_count;
    return 0;
}

static void usage(const char *argv0) {
    fprintf(stderr, "Usage: %s <output_dir>\n", argv0);
}

int main(int argc, char **argv) {
    if (argc < 2) {
        usage(argv[0]);
        return 2;
    }
    const char *outdir = argv[1];
    mkdir(outdir, 0755);

    void *video = NULL;
    void *depth = NULL;
    uint32_t video_ts = 0;
    uint32_t depth_ts = 0;
    int width = 640;
    int height = 480;

    int vr = freenect_sync_get_video(&video, &video_ts, 0, FREENECT_VIDEO_RGB);
    if (vr != 0 || !video) {
        fprintf(stderr, "freenect_video_error=%d\n", vr);
        freenect_sync_stop();
        return 10;
    }
    int dr = freenect_sync_get_depth(&depth, &depth_ts, 0, FREENECT_DEPTH_11BIT);
    if (dr != 0 || !depth) {
        fprintf(stderr, "freenect_depth_error=%d\n", dr);
        freenect_sync_stop();
        return 11;
    }

    char rgb_path[4096];
    char depth_path[4096];
    snprintf(rgb_path, sizeof(rgb_path), "%s/kinect_rgb.ppm", outdir);
    snprintf(depth_path, sizeof(depth_path), "%s/kinect_depth.pgm", outdir);

    int valid = 0;
    int near_px = 0;
    int wr = write_rgb_ppm(rgb_path, (const uint8_t *)video, width, height);
    int wd = write_depth_pgm(depth_path, (const uint16_t *)depth, width, height, &valid, &near_px);
    freenect_sync_stop();
    if (wr != 0 || wd != 0) {
        fprintf(stderr, "write_error rgb=%d depth=%d errno=%d\n", wr, wd, errno);
        return 12;
    }
    double near_ratio = valid > 0 ? (double)near_px / (double)valid : 0.0;
    printf("{\"ok\":true,\"rgb\":\"%s\",\"depth\":\"%s\",\"width\":%d,\"height\":%d,\"video_ts\":%u,\"depth_ts\":%u,\"valid_depth_pixels\":%d,\"near_ratio\":%.6f}\n", rgb_path, depth_path, width, height, video_ts, depth_ts, valid, near_ratio);
    return 0;
}
