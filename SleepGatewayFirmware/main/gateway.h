#pragma once
#include <stdint.h>
#include <stdbool.h>
#include <stddef.h>
#define BED_COUNT 3
typedef struct {
    int hr10, rr, seq, mv, pct, status, pressure;
    uint8_t version[3];
} sample_t;
static inline uint8_t base_posture(const sample_t *s) {
    return ((uint8_t)s->status >> 2) & 0x0f;
}
uint16_t modbus(const uint8_t *p, size_t n);
bool decode_base(const uint8_t *p, size_t n, sample_t *out);
void central_start(void);
void central_command(const char *cmd);
void send_event(const char *suffix, bool retain, const char *format, ...) __attribute__((format(printf,3,4)));

#define HOSPITAL_SIZE 80
bool hospital_encode(uint8_t out[HOSPITAL_SIZE], uint16_t gateway, uint16_t sensor, const sample_t *sample);
bool hospital_report(unsigned slot, const sample_t *sample);
