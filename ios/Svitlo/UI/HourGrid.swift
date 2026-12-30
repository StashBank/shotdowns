import SwiftUI

struct HourGrid: View {
    var day: DaySchedule
    /// Поточна година, якщо це сьогодні.
    var currentHour: Int?

    var body: some View {
        VStack(spacing: 4) {
            ForEach([0, 12], id: \.self) { start in
                HStack(spacing: 2) {
                    ForEach(start..<start + 12, id: \.self) { hour in
                        cell(hour, day.slots.indices.contains(hour) ? day.slots[hour] : "yes")
                    }
                }
            }
        }
    }

    private func cell(_ hour: Int, _ slot: String) -> some View {
        let halves = slotHalves(slot)
        let isNow = hour == currentHour
        let shape = RoundedRectangle(cornerRadius: 4)
        return VStack(spacing: 1) {
            HStack(spacing: 0) {
                PowerFill(power: halves.first)
                PowerFill(power: halves.second)
            }
            .frame(height: 20)
            .clipShape(shape)
            .overlay(shape.strokeBorder(isNow ? Palette.now : Palette.line, lineWidth: isNow ? 2 : 1))
            Text(String(format: "%02d", hour))
                .font(.system(size: 10, weight: isNow ? .bold : .regular))
                .foregroundStyle(isNow ? Palette.text : Palette.mute)
        }
        .frame(maxWidth: .infinity)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(hourDescription(hour, slot))
    }
}

struct PowerFill: View {
    var power: Power

    var body: some View {
        switch power {
        case .on: Palette.powerOn
        case .off: Palette.powerOff
        case .maybe:
            Canvas { context, size in
                context.fill(Path(CGRect(origin: .zero, size: size)), with: .color(Palette.powerOn))
                var stripes = Path()
                for x in stride(from: -size.height, to: size.width, by: 7) {
                    stripes.move(to: CGPoint(x: x, y: size.height))
                    stripes.addLine(to: CGPoint(x: x + size.height, y: 0))
                }
                context.stroke(stripes, with: .color(Palette.powerOff), lineWidth: 2.5)
            }
        }
    }
}

struct PowerDot: View {
    var power: Power

    var body: some View {
        PowerFill(power: power)
            .frame(width: 10, height: 10)
            .clipShape(Circle())
            .padding(3)
            .overlay(Circle().strokeBorder(Palette.text, lineWidth: 2))
    }
}
