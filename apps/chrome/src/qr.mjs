import jsQR from 'jsqr';

export async function decodeQr(file) {
  if (file.size > 8 * 1024 * 1024) throw new Error('图片超过 8 MiB');
  const bitmap = await createImageBitmap(file);
  try {
    for (const limit of [2048, 1024]) {
      const scale = Math.min(1, limit / Math.max(bitmap.width, bitmap.height));
      const width = Math.max(1, Math.round(bitmap.width * scale)); const height = Math.max(1, Math.round(bitmap.height * scale));
      const context = new OffscreenCanvas(width, height).getContext('2d', { willReadFrequently: true });
      context.drawImage(bitmap, 0, 0, width, height);
      const found = jsQR(context.getImageData(0, 0, width, height).data, width, height);
      if (found?.data) return found.data;
    }
    return null;
  } finally { bitmap.close(); }
}
