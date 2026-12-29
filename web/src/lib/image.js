// Compresses an image file to a small JPEG data URL suitable for avatars/character pictures (<= ~16 KB like the
// Android app). Uses a canvas; resolves null when the file is not a readable image.
export async function compressImageFile(file, maxChars = 16000, maxDim = 384) {
  if (!file) return null;
  const dataUrl = await new Promise((resolve) => { const r = new FileReader(); r.onload = () => resolve(r.result); r.onerror = () => resolve(null); r.readAsDataURL(file); });
  if (!dataUrl) return null;
  const img = await new Promise((resolve) => { const i = new Image(); i.onload = () => resolve(i); i.onerror = () => resolve(null); i.src = dataUrl; });
  if (!img) return null;
  const scales = [1, 0.8, 0.64, 0.5, 0.4, 0.32];
  const qualities = [0.85, 0.7, 0.55, 0.42, 0.32];
  let smallest = null;
  for (const s of scales) {
    const w = Math.max(24, Math.round(Math.min(maxDim, img.naturalWidth || maxDim) * s));
    const h = Math.max(24, Math.round(Math.min(maxDim, img.naturalHeight || maxDim) * s));
    const canvas = document.createElement('canvas');
    canvas.width = w; canvas.height = h;
    const ctx = canvas.getContext('2d');
    if (!ctx) return null;
    ctx.fillStyle = '#ffffff'; ctx.fillRect(0, 0, w, h);
    ctx.drawImage(img, 0, 0, w, h);
    for (const q of qualities) {
      const out = canvas.toDataURL('image/jpeg', q);
      if (!smallest || out.length < smallest.length) smallest = out;
      if (out.length <= maxChars) return out;
    }
  }
  return smallest && smallest.length <= 40000 ? smallest : null;
}
