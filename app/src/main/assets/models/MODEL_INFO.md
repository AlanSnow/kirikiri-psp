# Depth Anything V2 Small (quantized ONNX)

- Upstream model: https://huggingface.co/depth-anything/Depth-Anything-V2-Small
- Exact ONNX artifact: https://huggingface.co/onnx-community/depth-anything-v2-small/resolve/4472b7362082ad9968fee890ca0f1e5aca36b93d/onnx/model_quantized.onnx
- License: Apache-2.0 (model repository metadata).
- File: depth_model.onnx; 27,258,801 bytes (~26.00 MiB).
- SHA-256: fcf51f1b230362b28690bb9d1809bf0431f29cad20534e3f589bd7285547f20d; matches upstream LFS metadata.
- ONNX opset 14; producer onnx.quantize; onnx.checker passed.
- Input: pixel_values, float32 NCHW [batch_size, 3, height, width]. RGB ImageNet means [0.485, 0.456, 0.406], std [0.229, 0.224, 0.225], pixels scaled by 1/255.
- Output: predicted_depth, float32 [batch_size, 14*floor(height/14), 14*floor(width/14)]. App uses [1,3,182,308] => [1,182,308] (portrait input uses [1,3,308,182]).
- Relative inverse depth: higher values indicate closer surfaces.
- App clamps to 2nd-98th percentiles, normalizes [0 farther, 1 nearer], and smooths the depth map. Character foreground uses alpha masking.
- Model is packaged in APK, copied to app-local files on first inference; no network required while running.
