/** API 4, available after the zpclready event. */
interface Window {
  readonly ZPCL?: {
    readonly game: "java" | "rust" | null
    readonly command: string
    readonly state: Record<string, unknown>
    /** Added in 4.1. Sizes are in dp. */
    readonly links?: readonly string[]
    openLink?(index: number): void
    resize?(width: number, height: number): void
    fullscreen?(): void
    close?(): void
    save(value: Record<string, unknown>): void
  }
}
interface WindowEventMap { zpclready: Event }
