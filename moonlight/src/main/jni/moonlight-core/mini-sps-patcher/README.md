# mini-sps-patcher

A small C99 library for patching H.264 Sequence Parameter Set (SPS) NAL units in Annex B bitstreams. It is intended for use across Moonlight clients to apply hardware-decoder compatibility and low-latency workarounds—such as overriding `level_idc`, `num_ref_frames`, and `profile_idc`, adjusting constraint set flags, and adding, updating, or stripping VUI and bitstream restriction fields—without pulling in a large media framework.

## Usage

Include `sps_patcher.h` and call `h264_sps_patch()` with an Annex B H.264 buffer and an `h264_sps_patch_config_t` (zero-initialized fields are left unchanged):

- Every SPS NALU in the input buffer is patched according to `config`; non-SPS NALUs and trailing bytes are copied unchanged.
- The output buffer is allocated internally and returned via `*outBuf` / `*outLength`. Free it with `h264_sps_patch_free()`.
- Returns `H264_SPS_PATCH_OK` on success or a negative `H264_SPS_PATCH_ERR_*` status code on failure.

Build with CMake (`CMakeLists.txt`). Both static and shared libraries are supported via the standard `BUILD_SHARED_LIBS` option.

## Vendored Dependencies

This repository includes a vendored (trimmed and hardened) copy of [h264bitstream](https://github.com/aizvorski/h264bitstream) under `h264bitstream/`.

## License

Licensed under the GNU Lesser General Public License v2.1 (or later), matching `h264bitstream`. See [LICENSE](LICENSE) for details.
