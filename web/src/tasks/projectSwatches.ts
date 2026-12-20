export interface ProjectSwatch {
  hex: string
  cssVar: string
  label: string
}

export const PROJECT_SWATCHES: readonly ProjectSwatch[] = [
  { hex: '#3D3A8C', cssVar: 'var(--ff-hema)', label: 'Hematoksilen mor' },
  { hex: '#C2486F', cssVar: 'var(--ff-eosin)', label: 'Eozin gül' },
  { hex: '#8C5A2E', cssVar: 'var(--ff-dab)', label: 'DAB kahve' },
  { hex: '#5B5E72', cssVar: 'var(--ff-ink-soft)', label: 'Kurşun gri' },
  { hex: '#B3261E', cssVar: 'var(--ff-danger)', label: 'Koyu kırmızı' },
  { hex: '#1D1E2C', cssVar: 'var(--ff-ink)', label: 'Mürekkep' },
] as const

export const DEFAULT_PROJECT_COLOR = PROJECT_SWATCHES[0]!.hex

export function projectDisplayColor(hex: string): string {
  const match = PROJECT_SWATCHES.find((swatch) => swatch.hex.toLowerCase() === hex.toLowerCase())
  return match ? match.cssVar : hex
}
