#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <libfreenect_sync.h>
#include <libfreenect.h>

static int parse_led(const char *s) {
    if (!strcmp(s, "off")) return LED_OFF;
    if (!strcmp(s, "green")) return LED_GREEN;
    if (!strcmp(s, "red")) return LED_RED;
    if (!strcmp(s, "yellow")) return LED_YELLOW;
    if (!strcmp(s, "blink_green")) return LED_BLINK_GREEN;
    if (!strcmp(s, "blink_red_yellow")) return LED_BLINK_RED_YELLOW;
    return -1;
}

int main(int argc, char **argv) {
    if (argc < 2) {
        fprintf(stderr, "Usage: %s tilt <degrees>|led <off|green|red|yellow|blink_green|blink_red_yellow>\n", argv[0]);
        return 2;
    }
    if (!strcmp(argv[1], "tilt")) {
        if (argc < 3) return 2;
        int angle = atoi(argv[2]);
        if (angle < -30) angle = -30;
        if (angle > 30) angle = 30;
        int rc = freenect_sync_set_tilt_degs(angle, 0);
        freenect_sync_stop();
        if (rc) { fprintf(stderr, "tilt_error=%d\n", rc); return 10; }
        printf("{\"ok\":true,\"tilt\":%d}\n", angle);
        return 0;
    }
    if (!strcmp(argv[1], "led")) {
        if (argc < 3) return 2;
        int led = parse_led(argv[2]);
        if (led < 0) return 2;
        int rc = freenect_sync_set_led((freenect_led_options)led, 0);
        freenect_sync_stop();
        if (rc) { fprintf(stderr, "led_error=%d\n", rc); return 11; }
        printf("{\"ok\":true,\"led\":\"%s\"}\n", argv[2]);
        return 0;
    }
    return 2;
}
