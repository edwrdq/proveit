import Foundation

/// Pages reached from the start screen.
enum Page: Hashable {
    case look, remind, history, friends, addFriend, newGroup, settings
    case day(String), person(String), group(String), share(String)
    case together(String), room(String)
    case report(user: String?, share: String?)
    #if os(macOS)
    case audience(String) // on the iPhone it slides up over the share page
    #endif
}
