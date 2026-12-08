SMB_RuntimeHealthCallbacks = {}
SMB_RuntimeHealthReport =
    '{"version":"' .. SMB_RuntimeHealthTestModule.EXPECTED_RUNTIME_VERSION
        .. '","noGo":"false","serverBridgeInstalled":"true"}'
SMB_RuntimeHealthSentServer = nil
SMB_RuntimeHealthPlayer = {}

local function smbRuntimeHealthTestEvent(name)
    return {
        Add = function(callback)
            SMB_RuntimeHealthCallbacks[name] = callback
        end,
    }
end

function require(name)
    assert(name == "SMB_RuntimeHealth")
    return SMB_RuntimeHealthTestModule
end

function smbRuntimeGetStatus()
    return SMB_RuntimeHealthReport
end

function sendServerCommand(player, module, command, payload)
    SMB_RuntimeHealthSentServer = {
        player = player,
        module = module,
        command = command,
        payload = payload,
    }
end

function Callout()
    error("Callout must never be used by SMB Runtime health")
end

Events = {
    OnServerStarted = smbRuntimeHealthTestEvent("OnServerStarted"),
    OnClientCommand = smbRuntimeHealthTestEvent("OnClientCommand"),
}
