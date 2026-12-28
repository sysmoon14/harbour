#pragma once

#include <stddef.h>
#include <stdint.h>

#ifdef MINI_SPS_PATCHER_SHARED
#  if defined(_WIN32)
#    ifdef MINI_SPS_PATCHER_BUILDING
#      define SPS_PATCHER_API __declspec(dllexport)
#    else
#      define SPS_PATCHER_API __declspec(dllimport)
#    endif
#  elif defined(__GNUC__) && __GNUC__ >= 4
#    define SPS_PATCHER_API __attribute__((visibility("default")))
#  else
#    define SPS_PATCHER_API
#  endif
#else
#  define SPS_PATCHER_API
#endif

#ifdef __cplusplus
extern "C" {
#endif

#define H264_SPS_PATCH_MAX_INPUT_SIZE (1024 * 1024)

#define H264_SPS_PATCH_OK                 0
#define H264_SPS_PATCH_ERR_INVALID_ARGS  -1
#define H264_SPS_PATCH_ERR_OUT_OF_MEMORY -2
#define H264_SPS_PATCH_ERR_NO_NALU       -3
#define H264_SPS_PATCH_ERR_SPS_TOO_LARGE -4
#define H264_SPS_PATCH_ERR_PARSE_FAILED  -5
#define H264_SPS_PATCH_ERR_WRITE_FAILED  -6

#define H264_SPS_PATCH_FLAG_STRIP_VUI_VIDEO_SIGNAL_TYPE          0x01
#define H264_SPS_PATCH_FLAG_STRIP_VUI_CHROMA_LOC_INFO            0x02
#define H264_SPS_PATCH_FLAG_ADD_OR_PATCH_BITSTREAM_RESTRICTIONS  0x04
#define H264_SPS_PATCH_FLAG_STRIP_BITSTREAM_RESTRICTIONS         0x08
#define H264_SPS_PATCH_FLAG_LEGACY_BITSTREAM_RESTRICTIONS        0x10
#define H264_SPS_PATCH_FLAG_CONSTRAINED_HIGH_PROFILE             0x20
#define H264_SPS_PATCH_FLAG_CLEAR_CONSTRAINT_FLAGS_4_5           0x40

typedef struct {
    uint8_t level_idc;      /* 0 = leave unchanged */
    uint8_t profile_idc;    /* 0 = leave unchanged */
    int num_ref_frames;     /* 0 = leave unchanged */
    uint32_t flags;         /* Bitmask of H264_SPS_PATCH_FLAG_* flags */
} h264_sps_patch_config_t;

/*
 * Scans an Annex B H.264 buffer, patches every SPS NALU according to config,
 * and copies all non-SPS NALUs and trailing bytes unchanged into a newly
 * allocated buffer returned via *outBuf / *outLength.
 *
 * The caller must free *outBuf using h264_sps_patch_free().
 *
 * Returns H264_SPS_PATCH_OK on success, or a negative H264_SPS_PATCH_ERR_*
 * status code on failure.
 */
SPS_PATCHER_API int h264_sps_patch(const uint8_t* inBuf, size_t inLength,
                                   const h264_sps_patch_config_t* config,
                                   uint8_t** outBuf, size_t* outLength);

SPS_PATCHER_API void h264_sps_patch_free(void* buf);

#ifdef __cplusplus
}
#endif
