export type SafeArea = Readonly<{ bottom: number; left: number; right: number; top: number }>

/**
 * How far in from each edge of the map the browser or the device covers it, in pixels: the
 * notch, the home indicator, the controls beside iPhone Duo's outer display. Read from the
 * canvas' `scroll-padding`, which styles.css sets to env(safe-area-inset-*).
 */
export function getSafeArea(canvas: Element | null | undefined): SafeArea {
  const style = canvas ? getComputedStyle(canvas) : undefined
  const read = (value: string | undefined) => Number.parseFloat(value ?? '') || 0

  return {
    bottom: read(style?.scrollPaddingBottom),
    left: read(style?.scrollPaddingLeft),
    right: read(style?.scrollPaddingRight),
    top: read(style?.scrollPaddingTop),
  }
}
