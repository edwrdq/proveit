// Clicks through the Mac app like a person: records, pauses, shrinks, ends, saves.
// It finds things by what VoiceOver would read, and clicks them with the mouse.
// Made for GitHub's Macs, which let programs do that. Needs the debug build.
// usage: mac-tour proveit.app output-folder picture-to-film.png
import AppKit
import ApplicationServices

let app = URL(filePath: CommandLine.arguments[1]), out = URL(filePath: CommandLine.arguments[2]), picture = CommandLine.arguments[3]
let data = URL.applicationSupportDirectory.appending(path: "io.github.edwrdq.proveit")
var wrong = 0, checks = 0, process = Process(), shots = 0

func wait(_ seconds: Double) { RunLoop.main.run(until: .now + seconds) }

func check(_ what: String, _ ok: Bool) {
    checks += 1
    if !ok { wrong += 1; shot("wrong") }
    print(ok ? "ok    \(what)" : "WRONG \(what)")
}

func shot(_ name: String) {
    shots += 1
    let p = Process()
    p.executableURL = URL(filePath: "/usr/sbin/screencapture")
    p.arguments = ["-x", out.appending(path: String(format: "%02d-%@.png", shots, name)).path]
    try! p.run(); p.waitUntilExit()
}

func start() {
    process = Process()
    process.executableURL = app.appending(path: "Contents/MacOS/proveit")
    process.environment = ProcessInfo.processInfo.environment.merging(["PROVEIT_PICTURE": picture]) { _, new in new }
    try! process.run()
}

// MARK: looking

func get(_ e: AXUIElement, _ key: String) -> AnyObject? {
    var value: AnyObject?
    return AXUIElementCopyAttributeValue(e, key as CFString, &value) == .success ? value : nil
}

func names(_ e: AXUIElement) -> [String] {
    [kAXDescriptionAttribute, kAXTitleAttribute, kAXValueAttribute].compactMap { get(e, $0) as? String }
}

func all() -> [AXUIElement] {
    var found: [AXUIElement] = []
    func walk(_ e: AXUIElement, _ depth: Int) {
        found.append(e)
        if depth < 40 { for child in get(e, kAXChildrenAttribute) as? [AXUIElement] ?? [] { walk(child, depth + 1) } }
    }
    let root = AXUIElementCreateApplication(process.processIdentifier)
    for w in get(root, kAXWindowsAttribute) as? [AXUIElement] ?? [] { walk(w, 0) }
    return found
}

func find(within seconds: Double = 8, _ match: (String) -> Bool) -> AXUIElement? {
    let end = Date.now + seconds
    repeat {
        let hits = all().filter { names($0).contains(where: match) }
        // The button rather than the text in it.
        if let e = hits.first(where: { get($0, kAXRoleAttribute) as? String == kAXButtonRole }) ?? hits.last { return e }
        wait(0.3)
    } while Date.now < end
    return nil
}

func sees(_ word: String, within seconds: Double = 8) -> Bool { find(within: seconds) { $0 == word } != nil }

func middle(_ e: AXUIElement) -> CGPoint? {
    guard let p = get(e, kAXPositionAttribute), let s = get(e, kAXSizeAttribute) else { return nil }
    var at = CGPoint.zero, size = CGSize.zero
    AXValueGetValue(p as! AXValue, .cgPoint, &at)
    AXValueGetValue(s as! AXValue, .cgSize, &size)
    return CGPoint(x: at.x + size.width / 2, y: at.y + size.height / 2)
}

/// The windows on screen, by size: the corner timer is 128 high.
func corner() -> Bool {
    let list = CGWindowListCopyWindowInfo([.optionOnScreenOnly], kCGNullWindowID) as? [[String: Any]] ?? []
    let mine = list.filter { $0[kCGWindowOwnerPID as String] as? Int32 == process.processIdentifier }
        .compactMap { ($0[kCGWindowBounds as String] as? [String: CGFloat])?["Height"] }
    return mine.contains(128) && !mine.contains { $0 > 500 }
}

// MARK: doing

func press(_ at: CGPoint, holding seconds: Double = 0.08) {
    func post(_ type: CGEventType) { CGEvent(mouseEventSource: nil, mouseType: type, mouseCursorPosition: at, mouseButton: .left)!.post(tap: .cghidEventTap) }
    post(.mouseMoved); wait(0.1); post(.leftMouseDown); wait(seconds); post(.leftMouseUp); wait(0.6)
}

func click(_ word: String, holding seconds: Double = 0.08) { click(word, holding: seconds) { $0 == word } }
func click(_ what: String, holding seconds: Double = 0.08, _ match: (String) -> Bool) {
    guard let e = find(match), let at = middle(e) else {
        check("there is something to click: \(what)", false)
        print("      seen: \(Set(all().flatMap(names)).sorted())")
        return
    }
    press(at, holding: seconds)
}

func type(_ text: String) {
    for c in text.utf16 {
        for down in [true, false] {
            let e = CGEvent(keyboardEventSource: nil, virtualKey: 0, keyDown: down)!
            var c = c
            e.keyboardSetUnicodeString(stringLength: 1, unicodeString: &c)
            e.post(tap: .cghidEventTap)
        }
        wait(0.05)
    }
}

func key(_ code: CGKeyCode, _ flags: CGEventFlags = []) {
    for down in [true, false] {
        let e = CGEvent(keyboardEventSource: nil, virtualKey: code, keyDown: down)!
        e.flags = flags
        e.post(tap: .cghidEventTap)
    }
    wait(0.6)
}
let enter: CGKeyCode = 36, escape: CGKeyCode = 53, w: CGKeyCode = 13

func files(_ folder: URL, _ ending: String) -> [String] {
    (FileManager.default.enumerator(atPath: folder.path)?.allObjects as? [String] ?? []).filter { $0.hasSuffix(ending) }
}
func frames() -> Int { files(data, ".jpg").filter { $0.contains("/frames/") }.count }

// MARK: the tour

setbuf(stdout, nil)
check("may click", AXIsProcessTrusted())
start()
check("opens", sees("start", within: 20))
wait(3.5); shot("start")

click("new tag"); type("chem"); key(enter)
check("makes a tag", sees("chem"))
click("timer minutes"); type("30"); key(enter)
check("changes the minutes", find { $0.hasPrefix("30") } != nil)
shot("timer")
click("stopwatch")

click("start")
check("records", sees("shrink"))
wait(11)
let some = frames()
check("films (\(some) pictures)", some >= 2)
shot("recording")
click("pause")
check("pauses", sees("resume"))
let before = frames(); wait(7)
check("films nothing in a pause", frames() == before)
click("resume")
check("goes on", sees("pause"))

click("shrink"); wait(1)
check("becomes small", corner()); shot("corner")
click("the time") { $0.hasSuffix(", recording") }
check("becomes big again", sees("shrink"))
key(w, .maskCommand); wait(1)
check("closing while recording makes it small", process.isRunning && corner())
click("pause")
check("pauses from the corner", sees("resume"))
click("resume")
click("end")
check("a short click does not end it", corner())
wait(1.5)
click("end", holding: 1.3)
check("ends", sees("done"))
check("makes the video", sees("save video", within: 30))
check("deletes the pictures after", frames() == 0)
wait(1); shot("finished")
click("save video")
check("saves it", sees("saved") && files(.moviesDirectory, "chem.mp4").count == 1)
click("play") { $0.hasPrefix("play,") }
shot("playing"); wait(1.5)
click("share"); wait(1.5); shot("share"); key(escape)
click("done")
check("goes to history", sees("month")); wait(1); shot("history")
click("month"); wait(1); shot("month"); click("week")
key(escape)
check("escape goes back", sees("start"))

click("my screen"); wait(2); shot("my-screen")
click("start")
check("records the screen", sees("shrink")); wait(11)
let screen = frames()
check("films the screen (\(screen) pictures)", screen >= 2)
kill(process.processIdentifier, SIGKILL); wait(1)
check("the pictures survive a crash", frames() >= screen)
start()
check("finds the session again", sees("carry on", within: 20)); shot("leftover")
click("end it")
check("makes its video too", sees("save video", within: 30)); wait(1); shot("screen-finished")
click("done"); wait(0.5); key(escape)

NSWorkspace.shared.open([URL(string: "proveit://add/abcd1234")!], withApplicationAt: app, configuration: .init()) { _, _ in }
check("a link opens the page for friends", sees("send code")); shot("link")
key(escape)
key(w, .maskCommand); wait(2)
check("closing quits", !process.isRunning)

print("\(checks) checks, \(wrong) wrong")
exit(wrong == 0 ? 0 : 1)
