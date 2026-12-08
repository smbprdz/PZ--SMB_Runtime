--        __     __
-- _|_   (_ ||\/|__) /\ _ _ _ _|   _
--  |    __)||  |__)/--|_| (_(_||_|/_
--                     |

local SMB_RuntimeHealth = require("SMB_RuntimeHealth") -- Server sends neutral codes so each client owns translation.
local SMB_RuntimeServer = { API_VERSION = 1 } -- Generic health surface has no leaf knowledge.
local SMB_RuntimeServerLogged = false -- Dedicated health summary is emitted once per Lua lifecycle.
local SMB_RuntimeServerHealth = nil -- Cached state is refreshed on startup and each explicit request.

local function smbRuntimeServerInspect()
    local healthy, status = SMB_RuntimeHealth.inspectServer(
        smbRuntimeGetStatus)
    SMB_RuntimeServerHealth = {
        state = healthy and SMB_RuntimeHealth.STATE_HEALTHY
            or SMB_RuntimeHealth.STATE_REPAIR_REQUIRED,
        code = status.code,
        version = status.version,
    }
    return SMB_RuntimeServerHealth
end

local function smbRuntimeServerInvokeResponse(player, payload)
    sendServerCommand(player, SMB_RuntimeHealth.MODULE,
        SMB_RuntimeHealth.COMMAND_STATUS, payload)
end

local function smbRuntimeServerRespond(player, request)
    local health = smbRuntimeServerInspect()
    local payload = {
        protocolVersion = SMB_RuntimeHealth.API_VERSION,
        requestId = request.requestId,
        playerNumber = request.playerNumber,
        state = health.state,
        code = health.code,
        version = health.version,
    }
    local accepted, detail = pcall(
        smbRuntimeServerInvokeResponse, player, payload)
    if not accepted then
        print("[SMB Runtime] Server health response failed detail="
            .. tostring(detail))
        return false
    end
    return true
end

local function smbRuntimeServerOnClientCommand(
    module, command, player, payload)
    if module ~= SMB_RuntimeHealth.MODULE
        or command ~= SMB_RuntimeHealth.COMMAND_REQUEST
        or player == nil
        or not SMB_RuntimeHealth.requestIsValid(payload) then
        return
    end
    smbRuntimeServerRespond(player, payload)
end

local function smbRuntimeServerOnServerStarted()
    if SMB_RuntimeServerLogged then
        return
    end
    SMB_RuntimeServerLogged = true
    local health = smbRuntimeServerInspect()
    print("[SMB Runtime] Dedicated companion health="
        .. tostring(health.state)
        .. " code=" .. tostring(health.code)
        .. " version=" .. tostring(health.version)
        .. " renderer=disabled")
    if health.state ~= SMB_RuntimeHealth.STATE_HEALTHY then
        print("[SMB Runtime] SERVER_REPAIR_REQUIRED stop the server and open "
            .. "SMB Runtime Tools/INSTALL.html on the server installation")
    end
end

SMB_RuntimeServer.inspect = smbRuntimeServerInspect
SMB_RuntimeServer.respond = smbRuntimeServerRespond

Events.OnServerStarted.Add(smbRuntimeServerOnServerStarted)
Events.OnClientCommand.Add(smbRuntimeServerOnClientCommand)

return SMB_RuntimeServer
