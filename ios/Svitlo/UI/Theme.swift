import SwiftUI
import UIKit

enum Palette {
    static let powerOn = color(0xBFE3DC, 0x2C6F66)
    static let powerOff = color(0x1B2A41, 0x05090F)
    static let now = color(0xF2A900, 0xF2A900)
    static let mute = color(0x5B6B7D, 0x92A3B5)
    static let line = color(0xD5DDE5, 0x2A3A4F)
    static let accent = color(0x1B2A41, 0xE8EEF4)
    static let onAccent = color(0xFFFFFF, 0x101C2C)
    static let background = color(0xEDF1F4, 0x0D1520)
    static let text = color(0x101C2C, 0xE8EEF4)
    static let surface = color(0xFFFFFF, 0x162233)
    static let error = color(0xB3261E, 0xFFB4AB)

    private static func color(_ light: UInt32, _ dark: UInt32) -> Color {
        Color(UIColor { traits in
            let hex = traits.userInterfaceStyle == .dark ? dark : light
            return UIColor(
                red: CGFloat(hex >> 16 & 0xFF) / 255, green: CGFloat(hex >> 8 & 0xFF) / 255,
                blue: CGFloat(hex & 0xFF) / 255, alpha: 1
            )
        })
    }
}

/// Кнопка на всю ширину, яка під час запиту показує індикатор.
struct WideButton: View {
    var title: String
    var busy = false
    var action: () -> Void

    var body: some View {
        Button(action: action) {
            ZStack {
                Text(title).fontWeight(.semibold).opacity(busy ? 0 : 1)
                if busy { ProgressView().tint(Palette.onAccent) }
            }
            .foregroundStyle(Palette.onAccent)
            .frame(maxWidth: .infinity, minHeight: 32)
        }
        .buttonStyle(.borderedProminent)
        .disabled(busy)
    }
}

struct ErrorText: View {
    var message: String?

    var body: some View {
        if let message { Text(message).foregroundStyle(Palette.error) }
    }
}
