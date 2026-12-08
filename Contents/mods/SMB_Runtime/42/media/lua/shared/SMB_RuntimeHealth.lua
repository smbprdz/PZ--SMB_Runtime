--        __     __
-- _|_   (_ ||\/|__) /\ _ _ _ _|   _
--  |    __)||  |__)/--|_| (_(_||_|/_
--                     |

local SMB_RuntimeHealth = { -- Shared data contract keeps health transport independent from every leaf mod.
    API_VERSION = 1,
    EXPECTED_RUNTIME_VERSION = "0.7.9",
    MODULE = "SMB_Runtime",
    COMMAND_REQUEST = "HealthRequestV1",
    COMMAND_STATUS = "HealthStatusV1",
    STATE_HEALTHY = "healthy",
    STATE_REPAIR_REQUIRED = "repair_required",
    CAUSE_NOT_ACTIVE = "not_active",
    CAUSE_VERSION = "version",
    CAUSE_GAME_BUILD = "game_build",
}
local SMB_RuntimeHealthModuleKeys = { -- Plain reason of a stopped Java mod, as the Runtime reports it, to its UI text.
    foreign_piece = "UI_SMB_Runtime_Module_ForeignPiece",
    load_order = "UI_SMB_Runtime_Module_LoadOrder",
    game_version = "UI_SMB_Runtime_Module_GameVersion",
    conflict = "UI_SMB_Runtime_Module_Conflict",
    failed = "UI_SMB_Runtime_Module_Failed",
    discovery_limit = "UI_SMB_Runtime_Module_DiscoveryLimit",
}

local function smbRuntimeHealthReadField(report, field)
    if type(report) ~= "string" or type(field) ~= "string" then
        return nil
    end
    return string.match(report, '"' .. field .. '":"([^"]*)"')
end

local function smbRuntimeHealthInspect(statusGetter, bridgeField)
    if type(statusGetter) ~= "function" then
        return false, {
            code = "runtime_not_loaded",
            version = nil,
        }
    end
    local accepted, report = pcall(statusGetter)
    if not accepted or type(report) ~= "string" then
        return false, {
            code = "runtime_status_unavailable",
            version = nil,
        }
    end
    local version = smbRuntimeHealthReadField(report, "version")
    if version ~= SMB_RuntimeHealth.EXPECTED_RUNTIME_VERSION then
        return false, {
            code = "runtime_version_mismatch",
            version = version,
        }
    end
    if smbRuntimeHealthReadField(report, "noGo") ~= "false" then
        return false, {
            code = "runtime_blocked",
            version = version,
            detail = smbRuntimeHealthReadField(report, "lastError"),
        }
    end
    if smbRuntimeHealthReadField(report, bridgeField) ~= "true" then
        return false, {
            code = "runtime_bridge_missing",
            version = version,
        }
    end
    return true, {
        code = "runtime_healthy",
        version = version,
    }
end

local function smbRuntimeHealthInspectLocal(statusGetter)
    return smbRuntimeHealthInspect(statusGetter, "bridgeInstalled")
end

local function smbRuntimeHealthInspectServer(statusGetter)
    return smbRuntimeHealthInspect(statusGetter, "serverBridgeInstalled")
end

local function smbRuntimeHealthLocalCause(result)
    if type(result) ~= "table" or result.code == "runtime_healthy" then
        return nil
    end
    if result.code == "runtime_version_mismatch" then
        return SMB_RuntimeHealth.CAUSE_VERSION
    end
    if result.code == "runtime_blocked" and type(result.detail) == "string"
        and string.match(result.detail, "^game_") ~= nil then
        return SMB_RuntimeHealth.CAUSE_GAME_BUILD
    end
    return SMB_RuntimeHealth.CAUSE_NOT_ACTIVE
end

local function smbRuntimeHealthModuleIssues(statusGetter)
    local issues = {}
    if type(statusGetter) ~= "function" then
        return issues
    end
    local accepted, report = pcall(statusGetter)
    if not accepted or type(report) ~= "string" then
        return issues
    end
    local field = smbRuntimeHealthReadField(report, "moduleIssues")
    if field == nil or field == "" then
        return issues
    end
    for entry in string.gmatch(field, "[^;]+") do
        local moduleId, modId, reason, target = string.match(
            entry, "^([^|]*)|([^|]*)|([^|]*)|([^|]*)$")
        if moduleId ~= nil and modId ~= "" and reason ~= "" then
            issues[#issues + 1] = {
                moduleId = moduleId,
                modId = modId,
                reason = reason,
                target = target,
            }
        end
    end
    return issues
end

local function smbRuntimeHealthModuleReasonKey(reason)
    return SMB_RuntimeHealthModuleKeys[reason] or SMB_RuntimeHealthModuleKeys.failed
end

local function smbRuntimeHealthRequestIsValid(payload)
    return type(payload) == "table"
        and payload.protocolVersion == SMB_RuntimeHealth.API_VERSION
        and type(payload.requestId) == "string"
        and string.match(payload.requestId, "^[A-Za-z0-9._-]+$") ~= nil
        and #payload.requestId >= 1 and #payload.requestId <= 64
        and type(payload.playerNumber) == "number"
        and payload.playerNumber == math.floor(payload.playerNumber)
        and payload.playerNumber >= 0 and payload.playerNumber < 4
end

local function smbRuntimeHealthResponseIsValid(payload)
    return smbRuntimeHealthRequestIsValid(payload)
        and (payload.state == SMB_RuntimeHealth.STATE_HEALTHY
            or payload.state == SMB_RuntimeHealth.STATE_REPAIR_REQUIRED)
        and (payload.version == nil or type(payload.version) == "string")
        and (payload.code == nil or type(payload.code) == "string")
end

SMB_RuntimeHealth.readField = smbRuntimeHealthReadField
SMB_RuntimeHealth.inspectLocal = smbRuntimeHealthInspectLocal
SMB_RuntimeHealth.inspectServer = smbRuntimeHealthInspectServer
SMB_RuntimeHealth.localCause = smbRuntimeHealthLocalCause
SMB_RuntimeHealth.moduleIssues = smbRuntimeHealthModuleIssues
SMB_RuntimeHealth.moduleReasonKey = smbRuntimeHealthModuleReasonKey
SMB_RuntimeHealth.requestIsValid = smbRuntimeHealthRequestIsValid
SMB_RuntimeHealth.responseIsValid = smbRuntimeHealthResponseIsValid

return SMB_RuntimeHealth
