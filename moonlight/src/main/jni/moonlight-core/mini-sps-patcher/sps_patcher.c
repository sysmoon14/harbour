#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

#include "h264bitstream/h264_stream.h"
#include "sps_patcher.h"

#define MAX_SPS_NALU_SIZE 8192

static bool ensure_capacity(uint8_t** buf, size_t* capacity, size_t required) {
    if (required <= *capacity) {
        return true;
    }

    size_t newCapacity = *capacity > 0 ? *capacity : required;
    while (newCapacity < required) {
        newCapacity *= 2;
    }

    uint8_t* grown = (uint8_t*)realloc(*buf, newCapacity);
    if (grown == NULL) {
        return false;
    }

    *buf = grown;
    *capacity = newCapacity;
    return true;
}

static bool apply_sps_patches(sps_t* sps, const h264_sps_patch_config_t* config) {
    bool modified = false;

    if (config->level_idc > 0 && sps->level_idc != config->level_idc) {
        sps->level_idc = config->level_idc;
        modified = true;
    }

    if (config->num_ref_frames > 0 && sps->num_ref_frames != config->num_ref_frames) {
        sps->num_ref_frames = config->num_ref_frames;
        modified = true;
    }

    if ((config->flags & H264_SPS_PATCH_FLAG_STRIP_VUI_VIDEO_SIGNAL_TYPE) && sps->vui_parameters_present_flag) {
        if (sps->vui.video_signal_type_present_flag || sps->vui.colour_description_present_flag) {
            sps->vui.video_signal_type_present_flag = 0;
            sps->vui.colour_description_present_flag = 0;
            modified = true;
        }
    }

    if ((config->flags & H264_SPS_PATCH_FLAG_STRIP_VUI_CHROMA_LOC_INFO) && sps->vui_parameters_present_flag) {
        if (sps->vui.chroma_loc_info_present_flag) {
            sps->vui.chroma_loc_info_present_flag = 0;
            modified = true;
        }
    }

    if (config->flags & H264_SPS_PATCH_FLAG_ADD_OR_PATCH_BITSTREAM_RESTRICTIONS) {
        if (!sps->vui_parameters_present_flag) {
            sps->vui_parameters_present_flag = 1;
            modified = true;
        }

        if (!sps->vui.bitstream_restriction_flag) {
            sps->vui.bitstream_restriction_flag = 1;
            sps->vui.motion_vectors_over_pic_boundaries_flag = 1;
            sps->vui.max_bytes_per_pic_denom = 2;
            sps->vui.max_bits_per_mb_denom = 1;
            sps->vui.log2_max_mv_length_horizontal = 16;
            sps->vui.log2_max_mv_length_vertical = 16;
            sps->vui.num_reorder_frames = 0;
            modified = true;
        }

        if (sps->vui.max_dec_frame_buffering != sps->num_ref_frames) {
            sps->vui.max_dec_frame_buffering = sps->num_ref_frames;
            modified = true;
        }

        if ((uint32_t)sps->vui.num_reorder_frames > (uint32_t)sps->vui.max_dec_frame_buffering) {
            sps->vui.num_reorder_frames = sps->vui.max_dec_frame_buffering;
            modified = true;
        }

        if ((config->flags & H264_SPS_PATCH_FLAG_LEGACY_BITSTREAM_RESTRICTIONS) &&
            (sps->vui.max_bytes_per_pic_denom != 2 || sps->vui.max_bits_per_mb_denom != 1)) {
            sps->vui.max_bytes_per_pic_denom = 2;
            sps->vui.max_bits_per_mb_denom = 1;
            modified = true;
        }
    } else if ((config->flags & H264_SPS_PATCH_FLAG_STRIP_BITSTREAM_RESTRICTIONS) && sps->vui_parameters_present_flag) {
        if (sps->vui.bitstream_restriction_flag) {
            sps->vui.bitstream_restriction_flag = 0;
            modified = true;
        }
    }

    if (config->profile_idc > 0 && sps->profile_idc != config->profile_idc) {
        sps->profile_idc = config->profile_idc;
        modified = true;
    }

    if (sps->profile_idc == 100 && (config->flags & H264_SPS_PATCH_FLAG_CONSTRAINED_HIGH_PROFILE)) {
        if (!sps->constraint_set4_flag || !sps->constraint_set5_flag) {
            sps->constraint_set4_flag = 1;
            sps->constraint_set5_flag = 1;
            modified = true;
        }
    } else if (config->flags & H264_SPS_PATCH_FLAG_CLEAR_CONSTRAINT_FLAGS_4_5) {
        if (sps->constraint_set4_flag || sps->constraint_set5_flag) {
            sps->constraint_set4_flag = 0;
            sps->constraint_set5_flag = 0;
            modified = true;
        }
    }

    return modified;
}

int h264_sps_patch(const uint8_t* inBuf, size_t inLength,
                   const h264_sps_patch_config_t* config,
                   uint8_t** outBuf, size_t* outLength) {
    if (outBuf != NULL) {
        *outBuf = NULL;
    }
    if (outLength != NULL) {
        *outLength = 0;
    }

    if (inBuf == NULL || config == NULL || outBuf == NULL || outLength == NULL ||
        inLength == 0 || inLength > H264_SPS_PATCH_MAX_INPUT_SIZE || config->num_ref_frames < 0) {
        return H264_SPS_PATCH_ERR_INVALID_ARGS;
    }

    size_t outCapacity = 0;
    uint8_t* out = NULL;
    int status = H264_SPS_PATCH_OK;
    h264_stream_t* stream = NULL;
    size_t pos = 0;
    size_t outSize = 0;
    size_t nalCount = 0;

    while (pos < inLength) {
        int remaining = (int)(inLength - pos);
        int nalStart = 0;
        int nalEnd = 0;
        int nalLen = find_nal_unit((uint8_t*)(inBuf + pos), remaining, &nalStart, &nalEnd);
        if (nalStart < 3 || nalEnd < nalStart || nalEnd > remaining) {
            if (nalCount == 0) {
                status = H264_SPS_PATCH_ERR_NO_NALU;
                goto error;
            }
            size_t tailLen = inLength - pos;
            if (!ensure_capacity(&out, &outCapacity, outSize + tailLen)) {
                status = H264_SPS_PATCH_ERR_OUT_OF_MEMORY;
                goto error;
            }
            memcpy(out + outSize, inBuf + pos, tailLen);
            outSize += tailLen;
            break;
        }

        /*
         * find_nal_unit() returns 0 with nalStart >= 3 and nalEnd == nalStart
         * for empty start codes (e.g. back-to-back start codes or 00 00 00).
         * Copy the prefix verbatim and keep scanning for subsequent NALUs.
         */
        if (nalLen <= 0) {
            if (!ensure_capacity(&out, &outCapacity, outSize + (size_t)nalStart)) {
                status = H264_SPS_PATCH_ERR_OUT_OF_MEMORY;
                goto error;
            }
            memcpy(out + outSize, inBuf + pos, (size_t)nalStart);
            outSize += (size_t)nalStart;
            pos += (size_t)nalStart;
            continue;
        }

        nalCount++;

        const uint8_t* nalData = inBuf + pos + nalStart;
        int forbiddenZeroBit = (nalData[0] >> 7) & 0x01;
        int nalUnitType = nalData[0] & 0x1F;

        if (forbiddenZeroBit == 0 && nalUnitType == NAL_UNIT_TYPE_SPS) {
            if (nalLen > MAX_SPS_NALU_SIZE) {
                status = H264_SPS_PATCH_ERR_SPS_TOO_LARGE;
                goto error;
            }

            if (stream == NULL) {
                stream = h264_new();
                if (stream == NULL) {
                    status = H264_SPS_PATCH_ERR_OUT_OF_MEMORY;
                    goto error;
                }
            }

            if (read_nal_unit(stream, (uint8_t*)nalData, nalLen) < 0) {
                status = H264_SPS_PATCH_ERR_PARSE_FAILED;
                goto error;
            }

            if (apply_sps_patches(stream->sps, config)) {
                int writeCapacity = nalLen * 2 + 64;
                if (!ensure_capacity(&out, &outCapacity, outSize + (size_t)nalStart + (size_t)writeCapacity)) {
                    status = H264_SPS_PATCH_ERR_OUT_OF_MEMORY;
                    goto error;
                }

                /*
                 * write_nal_unit() delegates to rbsp_to_nal(), which prepends a dummy 0x00
                 * byte at index 0 and starts the actual NALU header at index 1. Writing to
                 * out + outSize + nalStart - 1 and copying the original prefix/start code
                 * onto out[outSize..outSize + nalStart - 1] overwrites that dummy byte
                 * cleanly while keeping the NALU header at out[outSize + nalStart].
                 */
                int writeLength = write_nal_unit(stream, out + outSize + nalStart - 1, writeCapacity);
                if (writeLength < 2) {
                    status = H264_SPS_PATCH_ERR_WRITE_FAILED;
                    goto error;
                }

                memcpy(out + outSize, inBuf + pos, (size_t)nalStart);
                outSize += (size_t)nalStart + (size_t)(writeLength - 1);
                pos += (size_t)nalEnd;
                continue;
            }
        }

        if (!ensure_capacity(&out, &outCapacity, outSize + (size_t)nalEnd)) {
            status = H264_SPS_PATCH_ERR_OUT_OF_MEMORY;
            goto error;
        }
        memcpy(out + outSize, inBuf + pos, (size_t)nalEnd);
        outSize += (size_t)nalEnd;
        pos += (size_t)nalEnd;
    }

    h264_free(stream);

    if (nalCount == 0) {
        free(out);
        return H264_SPS_PATCH_ERR_NO_NALU;
    }

    *outBuf = out;
    *outLength = outSize;
    return H264_SPS_PATCH_OK;

error:
    h264_free(stream);
    free(out);
    return status;
}

void h264_sps_patch_free(void* buf) {
    free(buf);
}
