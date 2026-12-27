// Draws the app icon: swift icon.swift Sources/Assets.xcassets/AppIcon.appiconset/icon.png
import AppKit
let n = 1024.0, cs = CGColorSpaceCreateDeviceRGB()
let c = CGContext(data: nil, width: Int(n), height: Int(n), bitsPerComponent: 8, bytesPerRow: 0, space: cs, bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue)!
func rgb(_ h: Int, _ a: Double = 1) -> CGColor { CGColor(srgbRed: Double(h >> 16 & 255) / 255, green: Double(h >> 8 & 255) / 255, blue: Double(h & 255) / 255, alpha: a) }
func box(_ x: Double, _ y: Double, _ w: Double, _ h: Double, _ r: Double, _ col: CGColor) {
    c.setFillColor(col); c.addPath(CGPath(roundedRect: CGRect(x: x, y: y, width: w, height: h), cornerWidth: r, cornerHeight: r, transform: nil)); c.fillPath()
}
c.drawLinearGradient(CGGradient(colorsSpace: cs, colors: [rgb(0x2B1F58), rgb(0x0A0B18)] as CFArray, locations: [0, 1])!, start: CGPoint(x: 0, y: n), end: CGPoint(x: n, y: 0), options: [])
c.drawRadialGradient(CGGradient(colorsSpace: cs, colors: [rgb(0xFF6A3D, 0.35), rgb(0xFF6A3D, 0)] as CFArray, locations: [0, 1])!, startCenter: CGPoint(x: 512, y: 330), startRadius: 0, endCenter: CGPoint(x: 512, y: 330), endRadius: 560, options: [])
// sound waves above the couch
for (i, h) in [90.0, 170, 250, 170, 90].enumerated() { box(512 - 22 + Double(i - 2) * 84, 700 - h / 2, 44, h, 22, rgb(0xF4F1FA)) }
// couch: legs, back, arms, seat
box(270, 200, 44, 70, 14, rgb(0xC24A25)); box(710, 200, 44, 70, 14, rgb(0xC24A25))
box(262, 330, 500, 210, 70, rgb(0xE85A30))
box(190, 250, 130, 230, 62, rgb(0xFF6A3D)); box(704, 250, 130, 230, 62, rgb(0xFF6A3D))
box(262, 250, 500, 130, 40, rgb(0xFF8358))
let rep = NSBitmapImageRep(cgImage: c.makeImage()!)
try! rep.representation(using: .png, properties: [:])!.write(to: URL(fileURLWithPath: CommandLine.arguments[1]))
