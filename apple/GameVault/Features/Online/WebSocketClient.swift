//! WebSocket client for connecting to the GameVault multiplayer server.
//!
//! Uses URLSession.webSocketTask to communicate with the Rust core server over
//! WebSocket using JSON-encoded messages.

import Foundation

/// A WebSocket client for connecting to the GameVault server.
@MainActor
final class WebSocketClient: ObservableObject {
    /// Whether the WebSocket is currently connected.
    @Published var isConnected = false

    /// Error message if connection failed.
    @Published var errorMessage: String?

    private var webSocketTask: URLSessionWebSocketTask?
    private var url: URL

    /// Create a WebSocket client for the given server URL.
    init(url: URL) {
        self.url = url
    }

    /// Connect to the WebSocket server.
    func connect() {
        guard !isConnected else { return }

        let request = URLRequest(url: url)
        webSocketTask = URLSession.shared.webSocketTask(with: request)
        webSocketTask?.resume()
        receive()

        isConnected = true
    }

    /// Disconnect from the WebSocket server.
    func disconnect() {
        webSocketTask?.cancel(with: .goingAway, reason: nil)
        webSocketTask = nil
        isConnected = false
    }

    /// Send a JSON-encoded message to the server.
    func send<T: Encodable>(_ message: T) {
        guard let data = try? JSONEncoder().encode(message),
              let jsonString = String(data: data, encoding: .utf8) else {
            return
        }
        webSocketTask?.send(.string(jsonString)) { error in
            if let error = error {
                DispatchQueue.main.async {
                    self.errorMessage = "Send error: \(error.localizedDescription)"
                }
            }
        }
    }

    /// Receive messages from the server.
    private func receive() {
        webSocketTask?.receive { [weak self] result in
            switch result {
            case .success(let message):
                switch message {
                case .text(let text):
                    self?.handleMessage(text)
                case .binary(let data):
                    self?.handleBinary(data)
                @unknown default:
                    break
                }
                self?.receive()
            case .failure(let error):
                DispatchQueue.main.async {
                    self?.errorMessage = "WebSocket error: \(error.localizedDescription)"
                    self?.isConnected = false
                }
            }
        }
    }

    /// Handle a text message from the server.
    private func handleMessage(_ text: String) {
        guard let data = text.data(using: .utf8) else { return }

        // Try to decode as a ServerMessage envelope
        do {
            let envelope = try JSONDecoder().decode(Envelope<ServerMessage>.self, from: data)
            handleServerMessage(envelope.msg)
        } catch {
            // Try as raw ServerMessage (without envelope)
            do {
                let message = try JSONDecoder().decode(ServerMessage.self, from: data)
                handleServerMessage(message)
            } catch {
                // Silently ignore unparseable messages
            }
        }
    }

    /// Handle binary data from the server.
    private func handleBinary(_ data: Data) {
        do {
            let envelope = try JSONDecoder().decode(Envelope<ServerMessage>.self, from: data)
            handleServerMessage(envelope.msg)
        } catch {
            // Silently ignore unparseable messages
        }
    }

    /// Handle a server message.
    private func handleServerMessage(_ message: ServerMessage) {
        DispatchQueue.main.async {
            switch message {
            case .AuthResult(let ok, let token, let refreshToken, let error):
                if ok {
                    self.isConnected = true
                } else {
                    self.errorMessage = error ?? "Authentication failed"
                }
            case .Matched(let roomId, let seat, let seats, let gameId, let rating):
                print("Matched: room=\(roomId), seat=\(seat), seats=\(seats), game=\(gameId), rating=\(rating)")
            case .GameState(let roomId, let turn, let toMove, let outcome, let state, let historyLen):
                print("Game state: room=\(roomId), turn=\(turn), to_move=\(toMove), outcome=\(outcome ?? "ongoing"), bytes=\(state.count)")
            case .MoveAccepted(let seat, let code):
                print("Move accepted: seat=\(seat), code=\(code)")
            case .MoveRejected(let reason):
                print("Move rejected: \(reason)")
            case .GameOver(let outcome):
                print("Game over: \(outcome)")
            case .Reconnected(let seat):
                print("Reconnected: seat=\(seat)")
            case .Emote(let seat, let code):
                print("Emote: seat=\(seat), code=\(code)")
            case .Error(let code, let message, let fatal):
                self.errorMessage = "\(code): \(message)"
                print("Error: \(code): \(message)")
            case .Pong(let nonce):
                // Pong response to ping
                break
            }
        }
    }
}

/// Envelope for postcard/wire messages.
struct Envelope<M: Codable>: Codable {
    let version: UInt32
    let msg: M
}

/// Server message types that match the Rust core protocol.
enum ServerMessage: Codable {
    case authResult(ok: Bool, token: String?, refreshToken: String?, error: String?)
    case matched(roomId: String, seat: UInt8, seats: UInt8, gameId: String, rating: Double)
    case gameState(roomId: String, turn: UInt8, toMove: UInt8, outcome: String?, state: [UInt8], historyLen: Int)
    case moveAccepted(seat: UInt8, code: UInt32)
    case moveRejected(reason: String)
    case gameOver(outcome: String)
    case reconnected(seat: UInt8)
    case emote(seat: UInt8, code: String)
    case error(code: String, message: String, fatal: Bool)
    case pong(nonce: UInt64)
}