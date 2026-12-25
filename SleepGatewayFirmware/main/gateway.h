#pragma once
#include <stdint.h>
#include <stdbool.h>
#include <stddef.h>
#define BED_COUNT 3
typedef struct {
    int hr10, rr, seq, mv, pct, status, pressure;
    uint8_t version[3];
} sample_t;
uint16_t modbus(const uint8_t *p, size_t n);
bool decode_base(const uint8_t *p, size_t n, sample_t *out);
void central_start(void);
void central_command(const char *cmd);
void send_event(const char *suffix, bool retain, const char *format, ...) __attribute__((format(printf,3,4)));
