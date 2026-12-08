local callbacks = SMB_RuntimeHealthCallbacks
local player = SMB_RuntimeHealthPlayer
local VERSION = SMB_RuntimeHealthTestModule.EXPECTED_RUNTIME_VERSION
local request = {
    protocolVersion = 1,
    requestId = "health.p0.1",
    playerNumber = 0,
    clientVersion = VERSION,
}

assert(type(callbacks.OnServerStarted) == "function")
assert(type(callbacks.OnClientCommand) == "function")
callbacks.OnServerStarted()
callbacks.OnClientCommand(
    "SMB_Runtime", "HealthRequestV1", player, request)
assert(SMB_RuntimeHealthSentServer.player == player)
assert(SMB_RuntimeHealthSentServer.module == "SMB_Runtime")
assert(SMB_RuntimeHealthSentServer.command == "HealthStatusV1")
assert(SMB_RuntimeHealthSentServer.payload.state == "healthy")
assert(SMB_RuntimeHealthSentServer.payload.version == VERSION)

SMB_RuntimeHealthReport =
    '{"version":"0.3.1","noGo":"false","serverBridgeInstalled":"true"}'
request.requestId = "health.p0.2"
callbacks.OnClientCommand(
    "SMB_Runtime", "HealthRequestV1", player, request)
assert(SMB_RuntimeHealthSentServer.payload.state == "repair_required")
assert(SMB_RuntimeHealthSentServer.payload.code
    == "runtime_version_mismatch")

print("SMB_RUNTIME_HEALTH_SERVER_PASS")
