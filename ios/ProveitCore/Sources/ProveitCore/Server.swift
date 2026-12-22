import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking // on Linux the network code is a separate module
#endif

public struct ServerError: Error, Equatable, Sendable {
    /// The HTTP status, or 0 if no answer came at all.
    public let status: Int
    /// Lowercase and short, as the server sends it. Fit to be shown.
    public let message: String

    // Without this, only code inside this package could make one.
    public init(status: Int, message: String) {
        self.status = status
        self.message = message
    }

    public var isOffline: Bool { status == 0 }
    public var isSignedOut: Bool { status == 401 }
}

/// Talks to one proveit server. See server/README.md for every route.
public struct Server: Sendable {
    public let address: URL
    public var token: String?
    private let session: URLSession

    public init(address: URL, token: String? = nil) {
        self.address = address
        self.token = token
        let c = URLSessionConfiguration.ephemeral
        c.timeoutIntervalForRequest = 20
        session = URLSession(configuration: c)
    }

    /// Accepts what people type: "example.com" becomes https://example.com.
    public static func address(from text: String) -> URL? {
        let t = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !t.isEmpty, !t.contains(where: \.isWhitespace) else { return nil }
        guard var parts = URLComponents(string: t.contains("://") ? t : "https://" + t),
              ["https", "http"].contains(parts.scheme), let host = parts.host, !host.isEmpty else { return nil }
        while parts.path.hasSuffix("/") { parts.path.removeLast() }
        parts.query = nil
        parts.fragment = nil
        return parts.url
    }

    /// The raw request. `path` starts with /api and may carry a query.
    @discardableResult
    public func send(_ method: String, _ path: String, json: Data? = nil) async throws -> Data {
        guard let url = URL(string: address.absoluteString + path) else { throw ServerError(status: 0, message: "bad address") }
        var request = URLRequest(url: url)
        request.httpMethod = method
        if let json {
            request.httpBody = json
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        }
        if let token { request.setValue(token, forHTTPHeaderField: "Authorization") }
        let data: Data, response: URLResponse
        do { (data, response) = try await session.data(for: request) } catch {
            throw ServerError(status: 0, message: "no connection")
        }
        let status = (response as? HTTPURLResponse)?.statusCode ?? 0
        guard (200..<300).contains(status) else {
            struct Problem: Decodable { let message: String? }
            let text = (try? JSONDecoder().decode(Problem.self, from: data))?.message ?? "something went wrong"
            throw ServerError(status: status, message: text.lowercased().trimmingCharacters(in: CharacterSet(charactersIn: ".")))
        }
        return data
    }

    public func get<T: Decodable>(_ path: String, as _: T.Type = T.self) async throws -> T {
        try decode(await send("GET", path))
    }

    /// Any body of plain JSON values, such as ["code": "abc"].
    @discardableResult
    public func call(_ method: String, _ path: String, _ body: [String: JSON] = [:]) async throws -> Data {
        try await send(method, path, json: try JSONEncoder().encode(body))
    }

    /// The same, for when the answer matters.
    public func ask<T: Decodable>(_ method: String, _ path: String, _ body: [String: JSON] = [:], as _: T.Type = T.self) async throws -> T {
        try decode(await call(method, path, body))
    }

    public func decode<T: Decodable>(_ data: Data) throws -> T {
        do { return try JSONDecoder().decode(T.self, from: data) } catch {
            throw ServerError(status: 0, message: "not a proveit server")
        }
    }

    // MARK: signing in

    public struct SignedIn: Decodable, Sendable {
        public struct Record: Decodable, Sendable { public let id: String }
        public let token: String
        public let record: Record
    }

    /// Sends a code by email. The result goes into `signIn`.
    public func requestCode(email: String) async throws -> String {
        struct Asked: Decodable { let otpId: String }
        let data = try await call("POST", "/api/collections/users/request-otp", ["email": .string(email)])
        return try (decode(data) as Asked).otpId
    }

    public func signIn(request: String, code: String) async throws -> SignedIn {
        try decode(await call("POST", "/api/collections/users/auth-with-otp", ["otpId": .string(request), "password": .string(code)]))
    }

    public func refresh() async throws -> SignedIn {
        try decode(await call("POST", "/api/collections/users/auth-refresh"))
    }
}

/// A JSON value, for bodies made of a few mixed fields.
public enum JSON: Encodable, Sendable {
    case string(String), number(Double), bool(Bool), strings([String]), map([String: String])

    public func encode(to encoder: Encoder) throws {
        var c = encoder.singleValueContainer()
        switch self {
        case .string(let v): try c.encode(v)
        case .number(let v): v == v.rounded() ? try c.encode(Int64(v)) : try c.encode(v)
        case .bool(let v): try c.encode(v)
        case .strings(let v): try c.encode(v)
        case .map(let v): try c.encode(v)
        }
    }
}
