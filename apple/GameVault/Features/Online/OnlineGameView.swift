//! Online game screen for playing Tic Tac Toe over WebSocket.
//!
//! Connects to the GameVault server and allows the player to play Tic Tac Toe
//! against another human player over the network.

import SwiftUI

/// Online game screen for playing Tic Tac Toe over WebSocket.
struct OnlineGameView: View {
    @State private var serverURL: String = "ws://localhost:8080/ws"
    @State private var deviceId: String = UUID().uuidString
    @State private var isConnected = false
    @State private var statusMessage = "Enter server URL and click Connect"
    @State private var gameBoard: [[String]] = Array(repeating: Array(repeating: "", count: 3), count: 3)
    @State private var currentTurn = "X"
    @State private var gameResult: String?

    @StateObject private var webSocketClient = WebSocketClient(url: URL(string: "ws://localhost:8080/ws")!)

    var body: some View {
        NavigationView {
            VStack(spacing: 20) {
                // Connection section
                VStack(spacing: 12) {
                    Text("Online Multiplayer")
                        .font(.title2)
                        .fontWeight(.semibold)

                    TextField("Server URL", text: $serverURL)
                        .textFieldStyle(.roundedBorder)
                        .textInputAutocapitalization(.never)
                        .disableAutocorrection(true)

                    TextField("Device ID", text: $deviceId)
                        .textFieldStyle(.roundedBorder)
                        .textInputAutocapitalization(.none)
                        .disableAutocorrection(true)

                    Button(action: toggleConnection) {
                        HStack {
                            Image(systemName: isConnected ? "wifi" : "wifi.slash")
                            Text(isConnected ? "Disconnect" : "Connect")
                        }
                        .frame(maxWidth: .infinity)
                        .padding()
                        .background(isConnected ? Color.red : Color.blue)
                        .foregroundColor(.white)
                        .cornerRadius(8)
                    }
                }
                .padding()

                // Game board
                if isConnected {
                    VStack(spacing: 10) {
                        Text("Tic Tac Toe - Online")
                            .font(.headline)

                        Text(statusMessage)
                            .font(.subheadline)
                            .foregroundColor(.secondary)

                        // 3x3 grid
                        VStack(spacing: 4) {
                            ForEach(0..<3) { row in
                                HStack(spacing: 4) {
                                    ForEach(0..<3) { col in
                                        Button(action: {
                                            makeMove(row: row, col: col)
                                        }) {
                                            Text(gameBoard[row][col])
                                                .font(.system(size: 40, weight: .bold))
                                                .foregroundColor(gameBoard[row][col] == "X" ? .blue : gameBoard[row][col] == "O" ? .red : .primary)
                                                .frame(maxWidth: .infinity, maxHeight: .infinity)
                                                .background(Color(.systemGray6))
                                                .cornerRadius(8)
                                        }
                                    }
                                }
                            }
                        }
                        .padding()

                        if let result = gameResult {
                            Text(result)
                                .font(.headline)
                                .foregroundColor(.green)
                        }
                    }
                } else {
                    Text("Connect to a server to play online")
                        .foregroundColor(.secondary)
                }

                Spacer()
            }
            .padding()
            .navigationTitle("Online Game")
        }
    }

    /// Toggle connection to the server.
    private func toggleConnection() {
        if isConnected {
            webSocketClient.disconnect()
            isConnected = false
            statusMessage = "Disconnected"
        } else {
            if let url = URL(string: serverURL) {
                webSocketClient = WebSocketClient(url: url)
                webSocketClient.connect()
                isConnected = true
                statusMessage = "Connecting..."
            }
        }
    }

    /// Make a move at the given cell.
    private func makeMove(row: Int, col: Int) {
        guard isConnected, gameBoard[row][col].isEmpty else { return }

        // Send move to server
        let moveData: [String: Any] = [
            "row": row,
            "col": col,
            "player": currentTurn
        ]

        if let jsonData = try? JSONSerialization.data(withJSONObject: moveData),
           let jsonString = String(data: jsonData, encoding: .utf8) {
            webSocketClient.webSocketTask?.send(.string(jsonString)) { error in
                if let error = error {
                    DispatchQueue.main.async {
                        statusMessage = "Send error: \(error.localizedDescription)"
                    }
                }
            }
        }

        // Update local board immediately
        gameBoard[row][col] = currentTurn
        currentTurn = currentTurn == "X" ? "O" : "X"
        statusMessage = "Waiting for opponent..."
    }
}

struct OnlineGameView_Previews: PreviewProvider {
    static var previews: some View {
        OnlineGameView()
    }
}