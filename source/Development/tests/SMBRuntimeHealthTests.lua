local health = SMB_RuntimeHealthTestModule
local VERSION = health.EXPECTED_RUNTIME_VERSION

local function healthyLocal()
    return '{"version":"' .. VERSION .. '","noGo":"false","bridgeInstalled":"true"}'
end

local function healthyServer()
    return '{"version":"' .. VERSION .. '","noGo":"false","serverBridgeInstalled":"true"}'
end

local function blockedLocal()
    return '{"version":"' .. VERSION .. '","noGo":"true","bridgeInstalled":"true"}'
end

local function oldLocal()
    return '{"version":"0.3.1","noGo":"false","bridgeInstalled":"true"}'
end

local function throwingStatus()
    error("fixture_status_error")
end

local ok, result = health.inspectLocal(healthyLocal)
assert(ok and result.code == "runtime_healthy")
ok, result = health.inspectServer(healthyServer)
assert(ok and result.code == "runtime_healthy")
ok, result = health.inspectLocal(nil)
assert(not ok and result.code == "runtime_not_loaded")
ok, result = health.inspectLocal(throwingStatus)
assert(not ok and result.code == "runtime_status_unavailable")
ok, result = health.inspectLocal(oldLocal)
assert(not ok and result.code == "runtime_version_mismatch")
ok, result = health.inspectLocal(blockedLocal)
assert(not ok and result.code == "runtime_blocked")
ok, result = health.inspectLocal(function()
    return '{"version":"' .. VERSION .. '","noGo":"false","bridgeInstalled":"false"}'
end)
assert(not ok and result.code == "runtime_bridge_missing")
ok, result = health.inspectLocal(function()
    return "malformed"
end)
assert(not ok and result.code == "runtime_version_mismatch")

local request = {
    protocolVersion = 1,
    requestId = "health.p0.1",
    playerNumber = 0,
}
assert(health.requestIsValid(request))
assert(not health.requestIsValid({
    protocolVersion = 2,
    requestId = "health.p0.1",
    playerNumber = 0,
}))
assert(health.responseIsValid({
    protocolVersion = 1,
    requestId = "health.p0.1",
    playerNumber = 0,
    state = "healthy",
    code = "runtime_healthy",
    version = VERSION,
}))
assert(not health.responseIsValid({
    protocolVersion = 1,
    requestId = "health.p0.1",
    playerNumber = 0,
    state = "unknown",
}))

assert(health.localCause({ code = "runtime_healthy" }) == nil)
assert(health.localCause({ code = "runtime_not_loaded" })
    == health.CAUSE_NOT_ACTIVE)
assert(health.localCause({ code = "runtime_bridge_missing" })
    == health.CAUSE_NOT_ACTIVE)
assert(health.localCause({ code = "runtime_version_mismatch" })
    == health.CAUSE_VERSION)
assert(health.localCause({ code = "runtime_blocked",
    detail = "transformer_registration_failed:x" }) == health.CAUSE_NOT_ACTIVE)
ok, result = health.inspectLocal(function()
    return '{"version":"' .. VERSION .. '","noGo":"true","bridgeInstalled":"true",'
        .. '"lastError":"game_profile_not_certified:ABC"}'
end)
assert(not ok and result.code == "runtime_blocked"
    and result.detail == "game_profile_not_certified:ABC"
    and health.localCause(result) == health.CAUSE_GAME_BUILD)

local issues = health.moduleIssues(function()
    return '{"version":"' .. VERSION .. '","noGo":"false","bridgeInstalled":"true",'
        .. '"moduleIssues":"com.simbaproduz.shadow|SMB_SHADOW|foreign_piece|zombie/iso/IsoChunk;'
        .. 'com.simbaproduz.gore|SMB_GORE|load_order|zombie/iso/IsoObject;broken;'
        .. 'com.simbaproduz.dread||failed|"}'
end)
assert(#issues == 2)
assert(issues[1].modId == "SMB_SHADOW" and issues[1].reason == "foreign_piece"
    and issues[1].target == "zombie/iso/IsoChunk")
assert(issues[2].moduleId == "com.simbaproduz.gore" and issues[2].reason == "load_order")
assert(#health.moduleIssues(function()
    return '{"version":"' .. VERSION .. '","moduleIssues":""}'
end) == 0)
assert(#health.moduleIssues(nil) == 0)
assert(#health.moduleIssues(function()
    error("status failed")
end) == 0)
assert(health.moduleReasonKey("foreign_piece") == "UI_SMB_Runtime_Module_ForeignPiece")
assert(health.moduleReasonKey("load_order") == "UI_SMB_Runtime_Module_LoadOrder")
assert(health.moduleReasonKey("game_version") == "UI_SMB_Runtime_Module_GameVersion")
assert(health.moduleReasonKey("conflict") == "UI_SMB_Runtime_Module_Conflict")
assert(health.moduleReasonKey("something_new") == "UI_SMB_Runtime_Module_Failed")
assert(health.moduleReasonKey("discovery_limit") == "UI_SMB_Runtime_Module_DiscoveryLimit")
local leftOut = health.moduleIssues(function()
    return '{"version":"' .. VERSION .. '","moduleIssues":"|SMB_GORE|discovery_limit|"}'
end)
assert(#leftOut == 1 and leftOut[1].moduleId == "" and leftOut[1].modId == "SMB_GORE"
    and leftOut[1].reason == "discovery_limit" and leftOut[1].target == "")

print("SMB_RUNTIME_HEALTH_CLASSIFIER_PASS")
