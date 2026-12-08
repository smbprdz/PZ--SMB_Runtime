--        __     __
-- _|_   (_ ||\/|__) /\ _ _ _ _|   _
--  |    __)||  |__)/--|_| (_(_||_|/_
--                     |

local SMB_RuntimeHealth = require("SMB_RuntimeHealth") -- Shared contract carries only versioned health codes.
local SMB_RuntimeClient = { API_VERSION = 1 } -- Public diagnostics remain generic and leaf-independent.
local SMB_RuntimeClientLogged = false -- Boot status is emitted once per Lua lifecycle.
local SMB_RuntimeClientPlayers = {} -- At most four local player slots retain tiny health state.
local SMB_RuntimeClientRequestCounter = 0 -- Connection-local IDs correlate server replies without player data.
local SMB_RuntimeClientServerTimeoutMs = 15000 -- Missing replies become an actionable server diagnostic.
local SMB_RuntimeClientServerRetryIntervalMs = 3000 -- Early multiplayer requests retry after the command channel is ready.
local SMB_RuntimeClientServerRetryLimit = 3 -- Bounded retries avoid permanent traffic and false warnings.
local SMB_RuntimeClientReminderIntervalMs = 600000 -- A pending problem is repeated at most every ten minutes of play.
local SMB_RuntimeClientUnverifiedRetryIntervalMs = 30000 -- An unanswered server check keeps asking slowly instead of giving up.
local SMB_RuntimeClientUnverifiedGraceMs = 45000 -- A server that answers late within this grace never shows a warning.
local SMB_RuntimeClientModId = "SMB_Runtime" -- Dependents are the active mods that require this ID.
local SMB_RuntimeClientInstallerFolder = "Tools/Windows" -- INSTALL.cmd lives here inside the Runtime mod folder.
local SMB_RuntimeClientNoticeWidth = 620 -- Main menu notice width; the vanilla modal grows to fit its text.
local SMB_RuntimeClientNoticeHeight = 200 -- Initial main menu notice height before the text sets it.
local SMB_RuntimeClientNotice = nil -- The open main menu notice, at most one per menu visit.
local SMB_RuntimeClientModuleCheckIntervalMs = 5000 -- A Java mod switched off when its game piece loads is noticed within seconds.
local SMB_RuntimeClientEnterDelayMs = 3000 -- A reminder said while the world was still loading is said again this long after play starts.

local function smbRuntimeClientTimestampMs()
    if type(getTimestampMs) == "function" then
        return getTimestampMs()
    end
    return 0
end

local function smbRuntimeClientStatus()
    if type(smbRuntimeGetStatus) ~= "function" then
        return "runtime_not_installed"
    end
    local accepted, status = pcall(smbRuntimeGetStatus)
    if not accepted then
        return "runtime_status_error=" .. tostring(status)
    end
    return tostring(status)
end

local function smbRuntimeClientIsMultiplayer()
    return type(isClient) == "function" and isClient()
end

local function smbRuntimeClientIsCoopHost()
    if type(isCoopHost) ~= "function" then
        return false
    end
    local accepted, host = pcall(isCoopHost)
    return accepted and host == true
end

local function smbRuntimeClientModIdOf(value)
    local id = string.gsub(tostring(value), "^\\", "")
    return id
end

local function smbRuntimeClientRequiresRuntime(modInfo)
    if modInfo == nil or modInfo.getRequire == nil then
        return false
    end
    local accepted, requires = pcall(modInfo.getRequire, modInfo)
    if not accepted or requires == nil then
        return false
    end
    for index = 0, requires:size() - 1 do
        if smbRuntimeClientModIdOf(requires:get(index)) == SMB_RuntimeClientModId then
            return true
        end
    end
    return false
end

local function smbRuntimeClientDependentCount()
    if type(getActivatedMods) ~= "function"
        or type(getModInfoByID) ~= "function" then
        return 0
    end
    local accepted, mods = pcall(getActivatedMods)
    if not accepted or mods == nil then
        return 0
    end
    local count = 0
    for index = 0, mods:size() - 1 do
        local id = smbRuntimeClientModIdOf(mods:get(index))
        if id ~= SMB_RuntimeClientModId
            and smbRuntimeClientRequiresRuntime(getModInfoByID(id)) then
            count = count + 1
        end
    end
    return count
end

local function smbRuntimeClientIsActivated(modId)
    if type(getActivatedMods) ~= "function" then
        return false
    end
    local accepted, mods = pcall(getActivatedMods)
    if not accepted or mods == nil then
        return false
    end
    for index = 0, mods:size() - 1 do
        if smbRuntimeClientModIdOf(mods:get(index)) == modId then
            return true
        end
    end
    return false
end

local function smbRuntimeClientModName(modId)
    if type(getModInfoByID) ~= "function" then
        return modId
    end
    local info = getModInfoByID(modId)
    if info == nil or info.getName == nil then
        return modId
    end
    local accepted, name = pcall(info.getName, info)
    if not accepted or name == nil or tostring(name) == "" then
        return modId
    end
    return tostring(name)
end

local function smbRuntimeClientPieceName(target)
    if type(target) ~= "string" or target == "" then
        return nil
    end
    local piece = string.match(target, "([^/]+)$")
    return piece or target
end

local function smbRuntimeClientModuleProblems()
    local problems = {}
    local healthy = SMB_RuntimeHealth.inspectLocal(smbRuntimeGetStatus)
    if not healthy then
        return problems
    end
    local seen = {}
    for _, issue in ipairs(SMB_RuntimeHealth.moduleIssues(smbRuntimeGetStatus)) do
        if seen[issue.modId] == nil and smbRuntimeClientIsActivated(issue.modId) then
            seen[issue.modId] = true
            problems[#problems + 1] = {
                modId = issue.modId,
                name = smbRuntimeClientModName(issue.modId),
                reason = issue.reason,
                piece = smbRuntimeClientPieceName(issue.target),
            }
        end
    end
    return problems
end

local function smbRuntimeClientModuleLine(problem)
    return getText(SMB_RuntimeHealth.moduleReasonKey(problem.reason), problem.name)
end

local function smbRuntimeClientModuleSignature(problems)
    local parts = {}
    for _, problem in ipairs(problems) do
        parts[#parts + 1] = problem.modId .. ":" .. tostring(problem.reason)
    end
    return table.concat(parts, ",")
end

local function smbRuntimeClientMessageKey(state)
    if state == nil or state.dependents == 0 then
        return nil
    end
    if state.localRepairRequired then
        if state.localCause == SMB_RuntimeHealth.CAUSE_GAME_BUILD then
            return "UI_SMB_Runtime_Health_LocalGameBuild"
        end
        return "UI_SMB_Runtime_Health_LocalRepair"
    end
    if state.serverState == "repair_required" then
        if smbRuntimeClientIsCoopHost() then
            return "UI_SMB_Runtime_Health_HostRepair"
        end
        return "UI_SMB_Runtime_Health_ServerRepair"
    end
    if state.serverState == "unverified" then
        return "UI_SMB_Runtime_Health_ServerUnverified"
    end
    return nil
end

local function smbRuntimeClientMessage(state)
    if state == nil or state.dependents == 0 then
        return nil, nil
    end
    local key = smbRuntimeClientMessageKey(state)
    if key ~= nil then
        return key, getText(key)
    end
    local problems = state.moduleProblems
    if problems == nil or #problems == 0 then
        return nil, nil
    end
    if #problems == 1 then
        return "UI_SMB_Runtime_Module_WorldOne", getText("UI_SMB_Runtime_Module_WorldOne",
            problems[1].name)
    end
    return "UI_SMB_Runtime_Module_WorldMany", getText("UI_SMB_Runtime_Module_WorldMany",
        problems[1].name, tostring(#problems - 1))
end

local function smbRuntimeClientSay(player, message)
    player:Say(message)
end

local function smbRuntimeClientShowReminder(state, now)
    local key, message = smbRuntimeClientMessage(state)
    if key == nil or state.player == nil
        or state.player.Say == nil then
        return false
    end
    if state.nextReminderAt ~= nil and now > 0
        and now < state.nextReminderAt then
        return false
    end
    local accepted, detail = pcall(
        smbRuntimeClientSay, state.player, message)
    if not accepted then
        print("[SMB Runtime] Health reminder failed code=say_failed detail="
            .. tostring(detail))
        return false
    end
    state.nextReminderAt = now > 0
        and now + SMB_RuntimeClientReminderIntervalMs or nil
    if state.firstUpdateAt ~= nil and now >= state.firstUpdateAt + SMB_RuntimeClientEnterDelayMs then
        state.shownSinceEnter = true
    else
        state.shownBeforeEnter = true
    end
    print("[SMB Runtime] Health reminder shown key=" .. key
        .. " nextMs=" .. tostring(SMB_RuntimeClientReminderIntervalMs))
    return true
end

local function smbRuntimeClientInvokeRequest(player, payload)
    sendClientCommand(player, SMB_RuntimeHealth.MODULE,
        SMB_RuntimeHealth.COMMAND_REQUEST, payload)
end

local function smbRuntimeClientRequestServer(state, now)
    if state.requestId == nil then
        SMB_RuntimeClientRequestCounter = SMB_RuntimeClientRequestCounter + 1
        if SMB_RuntimeClientRequestCounter > 2147483647 then
            SMB_RuntimeClientRequestCounter = 1
        end
        state.requestId = "health.p" .. tostring(state.playerNumber)
            .. "." .. tostring(SMB_RuntimeClientRequestCounter)
    end
    state.serverRequestAttempts = state.serverRequestAttempts + 1
    state.serverState = "waiting"
    if state.serverDeadline == nil then
        state.serverDeadline = now > 0
            and now + SMB_RuntimeClientServerTimeoutMs or nil
    end
    state.nextServerRequestAt = now > 0
        and now + SMB_RuntimeClientServerRetryIntervalMs or nil
    local payload = {
        protocolVersion = SMB_RuntimeHealth.API_VERSION,
        requestId = state.requestId,
        playerNumber = state.playerNumber,
        clientVersion = SMB_RuntimeHealth.EXPECTED_RUNTIME_VERSION,
    }
    if type(sendClientCommand) ~= "function" then
        state.serverState = "unverified"
        state.nextServerRequestAt = nil
        return false
    end
    local accepted, detail = pcall(
        smbRuntimeClientInvokeRequest, state.player, payload)
    if not accepted then
        if state.serverRequestAttempts >= SMB_RuntimeClientServerRetryLimit then
            state.serverState = "unverified"
            state.nextServerRequestAt = nil
        end
        print("[SMB Runtime] Server health request failed detail="
            .. tostring(detail))
        return false
    end
    return true
end

local function smbRuntimeClientInspectPlayer(playerNumber, player)
    if player == nil then
        return nil
    end
    local healthy, localStatus = SMB_RuntimeHealth.inspectLocal(
        smbRuntimeGetStatus)
    local now = smbRuntimeClientTimestampMs()
    local state = {
        player = player,
        playerNumber = playerNumber,
        localRepairRequired = not healthy,
        localCode = localStatus.code,
        localVersion = localStatus.version,
        localCause = SMB_RuntimeHealth.localCause(localStatus),
        dependents = smbRuntimeClientDependentCount(),
        serverState = "healthy",
        serverDeadline = nil,
        serverRequestAttempts = 0,
        nextServerRequestAt = nil,
        requestId = nil,
        nextReminderAt = nil,
        moduleProblems = smbRuntimeClientModuleProblems(),
        firstUpdateAt = nil,
        shownBeforeEnter = false,
        shownSinceEnter = false,
        nextModuleCheckAt = now > 0
            and now + SMB_RuntimeClientModuleCheckIntervalMs or nil,
    }
    state.moduleSignature = smbRuntimeClientModuleSignature(state.moduleProblems)
    SMB_RuntimeClientPlayers[playerNumber] = state
    if smbRuntimeClientIsMultiplayer() and state.dependents > 0 then
        smbRuntimeClientRequestServer(state, now)
    end
    print("[SMB Runtime] Health local=" .. tostring(localStatus.code)
        .. " version=" .. tostring(localStatus.version)
        .. " cause=" .. tostring(state.localCause)
        .. " dependents=" .. tostring(state.dependents)
        .. " multiplayer=" .. tostring(smbRuntimeClientIsMultiplayer())
        .. " stoppedMods=" .. (state.moduleSignature ~= "" and state.moduleSignature or "none"))
    smbRuntimeClientShowReminder(state, now)
    return state
end

local function smbRuntimeClientOnCreatePlayer(playerNumber)
    if type(getSpecificPlayer) ~= "function" then
        return
    end
    smbRuntimeClientInspectPlayer(
        playerNumber, getSpecificPlayer(playerNumber))
end

local function smbRuntimeClientOnPlayerUpdate(player)
    if player == nil or player.getPlayerNum == nil then
        return
    end
    local accepted, playerNumber = pcall(player.getPlayerNum, player)
    if not accepted then
        return
    end
    local state = SMB_RuntimeClientPlayers[playerNumber]
    if state == nil or state.player ~= player then
        return
    end
    local now = smbRuntimeClientTimestampMs()
    if state.firstUpdateAt == nil and now > 0 then
        state.firstUpdateAt = now
    end
    if state.shownBeforeEnter and not state.shownSinceEnter and state.firstUpdateAt ~= nil
        and now >= state.firstUpdateAt + SMB_RuntimeClientEnterDelayMs then
        state.nextReminderAt = nil
    end
    if state.serverState == "waiting"
        and state.serverDeadline ~= nil and now > 0
        and now >= state.serverDeadline then
        state.serverState = "unverified"
        state.serverDeadline = nil
        state.nextServerRequestAt = now + SMB_RuntimeClientUnverifiedRetryIntervalMs
        state.nextReminderAt = now + SMB_RuntimeClientUnverifiedGraceMs
        print("[SMB Runtime] Server health state=unverified code=response_timeout")
    elseif state.serverState == "unverified"
        and state.nextServerRequestAt ~= nil and now > 0
        and now >= state.nextServerRequestAt then
        state.nextServerRequestAt = now + SMB_RuntimeClientUnverifiedRetryIntervalMs
        if type(sendClientCommand) == "function" then
            local requested, detail = pcall(smbRuntimeClientInvokeRequest, state.player, {
                protocolVersion = SMB_RuntimeHealth.API_VERSION,
                requestId = state.requestId,
                playerNumber = state.playerNumber,
                clientVersion = SMB_RuntimeHealth.EXPECTED_RUNTIME_VERSION,
            })
            if not requested then
                print("[SMB Runtime] Server health retry failed detail=" .. tostring(detail))
            end
        end
    elseif state.serverState == "waiting"
        and state.nextServerRequestAt ~= nil and now > 0
        and now >= state.nextServerRequestAt
        and state.serverRequestAttempts < SMB_RuntimeClientServerRetryLimit then
        smbRuntimeClientRequestServer(state, now)
    end
    if state.dependents > 0 and state.nextModuleCheckAt ~= nil and now > 0
        and now >= state.nextModuleCheckAt then
        state.nextModuleCheckAt = now + SMB_RuntimeClientModuleCheckIntervalMs
        local problems = smbRuntimeClientModuleProblems()
        local signature = smbRuntimeClientModuleSignature(problems)
        if signature ~= state.moduleSignature then
            state.moduleProblems = problems
            state.moduleSignature = signature
            if #problems > 0 then
                state.nextReminderAt = nil
                print("[SMB Runtime] Java mods stopped " .. signature)
            end
        end
    end
    smbRuntimeClientShowReminder(state, now)
end

local function smbRuntimeClientOnServerCommand(module, command, payload)
    if module ~= SMB_RuntimeHealth.MODULE
        or command ~= SMB_RuntimeHealth.COMMAND_STATUS
        or not SMB_RuntimeHealth.responseIsValid(payload) then
        return
    end
    local state = SMB_RuntimeClientPlayers[payload.playerNumber]
    if state == nil or state.requestId ~= payload.requestId then
        return
    end
    state.serverState = payload.state
    state.serverDeadline = nil
    state.nextServerRequestAt = nil
    state.serverCode = payload.code
    state.serverVersion = payload.version
    state.nextReminderAt = nil
    print("[SMB Runtime] Server health state=" .. tostring(payload.state)
        .. " code=" .. tostring(payload.code)
        .. " version=" .. tostring(payload.version))
    smbRuntimeClientShowReminder(state, smbRuntimeClientTimestampMs())
end

local function smbRuntimeClientOnPlayerDeath(player)
    if player == nil or player.getPlayerNum == nil then
        return
    end
    local accepted, playerNumber = pcall(player.getPlayerNum, player)
    if accepted then
        SMB_RuntimeClientPlayers[playerNumber] = nil
    end
end

local function smbRuntimeClientInstallerPath()
    if type(getModInfoByID) ~= "function" then
        return nil
    end
    local info = getModInfoByID(SMB_RuntimeClientModId)
    if info == nil or info.getDir == nil then
        return nil
    end
    local accepted, dir = pcall(info.getDir, info)
    if not accepted or dir == nil then
        return nil
    end
    dir = tostring(dir)
    local separator = "/"
    if string.find(dir, "\\", 1, true) ~= nil then
        separator = "\\"
    end
    local folder = string.gsub(SMB_RuntimeClientInstallerFolder, "/", separator)
    return dir .. separator .. folder
end

local function smbRuntimeClientFolderOpenAllowed()
    if type(getModStorage) == "function" then
        return false, "refused_to_mods"
    end
    if type(showFolderInDesktop) ~= "function" then
        return false, "missing"
    end
    if type(isSystemWindows) ~= "function" or not isSystemWindows() then
        return false, "not_windows"
    end
    if type(isDesktopOpenSupported) ~= "function" or not isDesktopOpenSupported() then
        return false, "desktop_unsupported"
    end
    return true, "available"
end

local function smbRuntimeClientOpenInstaller(path)
    local allowed, reason = smbRuntimeClientFolderOpenAllowed()
    if path == nil or not allowed then
        if path ~= nil and reason == "refused_to_mods" then
            print("[SMB Runtime] Installer folder opened=false reason=" .. reason
                .. " path=" .. tostring(path))
        end
        return false
    end
    local accepted, detail = pcall(showFolderInDesktop, path)
    print("[SMB Runtime] Installer folder opened=" .. tostring(accepted)
        .. " path=" .. tostring(path)
        .. (accepted and "" or (" detail=" .. tostring(detail))))
    return accepted
end

local function smbRuntimeClientOnNoticeClick(target, button, path)
    SMB_RuntimeClientNotice = nil
    if button ~= nil and button.internal == "YES" then
        smbRuntimeClientOpenInstaller(path)
    end
end

local function smbRuntimeClientNoticeText(cause, path)
    local body = getText("UI_SMB_Runtime_Notice_NotActive")
    if cause == SMB_RuntimeHealth.CAUSE_VERSION then
        body = getText("UI_SMB_Runtime_Notice_Version")
    elseif cause == SMB_RuntimeHealth.CAUSE_GAME_BUILD then
        body = getText("UI_SMB_Runtime_Notice_GameBuild")
    end
    local text = " <SIZE:medium> SMB Runtime <LINE> <SIZE:small> <LINE> " .. body
    if cause ~= SMB_RuntimeHealth.CAUSE_GAME_BUILD then
        text = text .. " <LINE> <LINE> " .. getText("UI_SMB_Runtime_Notice_Steps")
        if path ~= nil then
            text = text .. " <LINE> <LINE> " .. getText("UI_SMB_Runtime_Notice_Folder")
                .. " <LINE> " .. path
        end
    end
    return text
end

local function smbRuntimeClientModuleNoticeText(problems)
    local text = " <SIZE:medium> SMB Runtime <LINE> <SIZE:small> <LINE> "
        .. getText("UI_SMB_Runtime_Module_Title")
    for _, problem in ipairs(problems) do
        text = text .. " <LINE> <LINE> " .. smbRuntimeClientModuleLine(problem)
        if problem.piece ~= nil then
            text = text .. " <LINE> " .. getText("UI_SMB_Runtime_Module_Piece", problem.piece)
        end
    end
    return text .. " <LINE> <LINE> " .. getText("UI_SMB_Runtime_Module_Steps")
end

local function smbRuntimeClientShowModuleNotice()
    local problems = smbRuntimeClientModuleProblems()
    if #problems == 0 then
        return false
    end
    local width = SMB_RuntimeClientNoticeWidth
    local height = SMB_RuntimeClientNoticeHeight
    local notice = ISModalRichText:new(
        getCore():getScreenWidth() / 2 - width / 2,
        getCore():getScreenHeight() / 2 - height / 2,
        width, height, smbRuntimeClientModuleNoticeText(problems), false,
        nil, smbRuntimeClientOnNoticeClick, nil, nil)
    notice:initialise()
    notice:addToUIManager()
    notice:setAlwaysOnTop(true)
    if JoypadState ~= nil and JoypadState.getMainMenuJoypad ~= nil then
        local joypadData = JoypadState.getMainMenuJoypad()
        if joypadData then
            joypadData.focus = notice
            updateJoypadFocus(joypadData)
        end
    end
    SMB_RuntimeClientNotice = notice
    print("[SMB Runtime] Menu notice shown cause=java_mods_stopped mods="
        .. smbRuntimeClientModuleSignature(problems))
    return true
end

local function smbRuntimeClientShowMenuNotice()
    if SMB_RuntimeClientNotice ~= nil or ISModalRichText == nil then
        return false
    end
    local healthy, localStatus = SMB_RuntimeHealth.inspectLocal(
        smbRuntimeGetStatus)
    if healthy then
        return smbRuntimeClientShowModuleNotice()
    end
    local dependents = smbRuntimeClientDependentCount()
    local cause = SMB_RuntimeHealth.localCause(localStatus)
    if dependents == 0 then
        print("[SMB Runtime] Menu notice silent code=" .. tostring(localStatus.code)
            .. " dependents=0")
        return false
    end
    local path = nil
    if cause ~= SMB_RuntimeHealth.CAUSE_GAME_BUILD then
        path = smbRuntimeClientInstallerPath()
    end
    local folderAllowed, folderReason = smbRuntimeClientFolderOpenAllowed()
    local canOpen = path ~= nil and folderAllowed
    local width = SMB_RuntimeClientNoticeWidth
    local height = SMB_RuntimeClientNoticeHeight
    local notice = ISModalRichText:new(
        getCore():getScreenWidth() / 2 - width / 2,
        getCore():getScreenHeight() / 2 - height / 2,
        width, height, smbRuntimeClientNoticeText(cause, path), canOpen,
        nil, smbRuntimeClientOnNoticeClick, nil, path)
    if canOpen then
        notice.yesText = "UI_SMB_Runtime_Notice_OpenFolder"
        notice.noText = "UI_Close"
    end
    notice:initialise()
    local openButton = notice.yes
    local closeButton = notice["no"]
    if canOpen and openButton ~= nil and closeButton ~= nil then
        openButton:setWidthToTitle(openButton.width)
        closeButton:setWidthToTitle(closeButton.width)
        openButton:setX(notice.width / 2 - openButton.width - 5)
        closeButton:setX(notice.width / 2 + 5)
    end
    notice:addToUIManager()
    notice:setAlwaysOnTop(true)
    if JoypadState ~= nil and JoypadState.getMainMenuJoypad ~= nil then
        local joypadData = JoypadState.getMainMenuJoypad()
        if joypadData then
            joypadData.focus = notice
            updateJoypadFocus(joypadData)
        end
    end
    SMB_RuntimeClientNotice = notice
    print("[SMB Runtime] Menu notice shown cause=" .. tostring(cause)
        .. " code=" .. tostring(localStatus.code)
        .. " dependents=" .. tostring(dependents)
        .. " folder=" .. tostring(path)
        .. " button=" .. tostring(canOpen)
        .. ((path ~= nil and folderReason == "refused_to_mods")
            and (" folderOpen=" .. folderReason) or ""))
    return true
end

local function smbRuntimeClientOnMainMenuEnter()
    local accepted, detail = pcall(smbRuntimeClientShowMenuNotice)
    if not accepted then
        print("[SMB Runtime] Menu notice failed detail=" .. tostring(detail))
    end
end

local function smbRuntimeClientOnGameBoot()
    if SMB_RuntimeClientLogged then
        return
    end
    SMB_RuntimeClientLogged = true
    print("[SMB Runtime] Lua companion loaded " .. smbRuntimeClientStatus())
end

local function smbRuntimeClientGetPlayerState(playerNumber)
    return SMB_RuntimeClientPlayers[playerNumber]
end

SMB_RuntimeClient.getStatus = smbRuntimeClientStatus
SMB_RuntimeClient.inspectPlayer = smbRuntimeClientInspectPlayer
SMB_RuntimeClient.getPlayerState = smbRuntimeClientGetPlayerState
SMB_RuntimeClient.showMenuNotice = smbRuntimeClientShowMenuNotice
SMB_RuntimeClient.dependentCount = smbRuntimeClientDependentCount
SMB_RuntimeClient.moduleProblems = smbRuntimeClientModuleProblems

Events.OnGameBoot.Add(smbRuntimeClientOnGameBoot)
Events.OnMainMenuEnter.Add(smbRuntimeClientOnMainMenuEnter)
Events.OnCreatePlayer.Add(smbRuntimeClientOnCreatePlayer)
Events.OnPlayerUpdate.Add(smbRuntimeClientOnPlayerUpdate)
Events.OnServerCommand.Add(smbRuntimeClientOnServerCommand)
Events.OnPlayerDeath.Add(smbRuntimeClientOnPlayerDeath)

return SMB_RuntimeClient
