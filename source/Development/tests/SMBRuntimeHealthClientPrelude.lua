SMB_RuntimeHealthCallbacks = {}
SMB_RuntimeHealthNow = 1000
SMB_RuntimeHealthReport =
    '{"version":"' .. SMB_RuntimeHealthTestModule.EXPECTED_RUNTIME_VERSION
        .. '","noGo":"false","bridgeInstalled":"true"}'
SMB_RuntimeHealthSentClient = nil
SMB_RuntimeHealthSentClientCount = 0
SMB_RuntimeHealthPlayer = {
    lines = {},
}

local function smbRuntimeHealthTestEvent(name)
    return {
        Add = function(callback)
            SMB_RuntimeHealthCallbacks[name] = callback
        end,
    }
end

function SMB_RuntimeHealthPlayer:Say(message)
    self.lines[#self.lines + 1] = message
end

function SMB_RuntimeHealthPlayer:getPlayerNum()
    return 0
end

function require(name)
    assert(name == "SMB_RuntimeHealth")
    return SMB_RuntimeHealthTestModule
end

function getTimestampMs()
    return SMB_RuntimeHealthNow
end

function getSpecificPlayer(playerNumber)
    assert(playerNumber == 0)
    return SMB_RuntimeHealthPlayer
end

function getText(key, ...)
    local values = { ... }
    if #values == 0 then
        return key
    end
    return key .. "(" .. table.concat(values, ",") .. ")"
end

SMB_RuntimeHealthModNames = { SMB_Tattoo = "SMB Tattoo", SMB_SHADOW = "SMB SHADOW" }

function isClient()
    return true
end

function smbRuntimeGetStatus()
    return SMB_RuntimeHealthReport
end

function sendClientCommand(player, module, command, payload)
    SMB_RuntimeHealthSentClientCount =
        SMB_RuntimeHealthSentClientCount + 1
    SMB_RuntimeHealthSentClient = {
        player = player,
        module = module,
        command = command,
        payload = payload,
    }
end

function Callout()
    error("Callout must never be used by SMB Runtime health")
end

SMB_RuntimeHealthActiveMods = { "SMB_Runtime", "SMB_Tattoo" }
SMB_RuntimeHealthRequires = { SMB_Tattoo = { "SMB_Runtime" } }
SMB_RuntimeHealthNotices = {}
SMB_RuntimeHealthOpenedFolders = {}

local function smbRuntimeHealthTestList(items)
    return {
        items = items,
        size = function(self)
            return #self.items
        end,
        get = function(self, index)
            return self.items[index + 1]
        end,
    }
end

function getActivatedMods()
    return smbRuntimeHealthTestList(SMB_RuntimeHealthActiveMods)
end

function getModInfoByID(id)
    return {
        getRequire = function(self)
            if SMB_RuntimeHealthRequires[id] == nil then
                return nil
            end
            return smbRuntimeHealthTestList(SMB_RuntimeHealthRequires[id])
        end,
        getDir = function(self)
            return "C:\\Steam\\workshop\\content\\108600\\3771291698\\mods\\" .. id
        end,
        getName = function(self)
            return SMB_RuntimeHealthModNames[id] or id
        end,
    }
end

function isSystemWindows()
    return true
end

function isDesktopOpenSupported()
    return true
end

function showFolderInDesktop(path)
    SMB_RuntimeHealthOpenedFolders[#SMB_RuntimeHealthOpenedFolders + 1] = path
end

function getCore()
    return {
        getScreenWidth = function(self)
            return 1280
        end,
        getScreenHeight = function(self)
            return 720
        end,
    }
end

local function smbRuntimeHealthTestButton(internal)
    return {
        internal = internal,
        width = 100,
        setWidthToTitle = function(self, minWidth)
            self.width = math.max(minWidth, 180)
        end,
        setX = function(self, x)
            self.x = x
        end,
    }
end

ISModalRichText = {}

function ISModalRichText:new(x, y, width, height, text, yesno, target, onclick, player, param1, param2)
    local notice = {
        x = x, y = y, width = width, height = height, text = text, yesno = yesno,
        target = target, onclick = onclick, param1 = param1, param2 = param2,
        yesText = "UI_Yes", noText = "UI_No",
    }
    setmetatable(notice, { __index = ISModalRichText })
    SMB_RuntimeHealthNotices[#SMB_RuntimeHealthNotices + 1] = notice
    return notice
end

function ISModalRichText:initialise()
    if self.yesno then
        self.yes = smbRuntimeHealthTestButton("YES")
        self.no = smbRuntimeHealthTestButton("NO")
    else
        self.ok = smbRuntimeHealthTestButton("OK")
    end
end

function ISModalRichText:addToUIManager()
    self.added = true
end

function ISModalRichText:setAlwaysOnTop(value)
    self.onTop = value
end

function ISModalRichText:click(internal)
    self.onclick(self.target, { internal = internal }, self.param1, self.param2)
end

Events = {
    OnGameBoot = smbRuntimeHealthTestEvent("OnGameBoot"),
    OnMainMenuEnter = smbRuntimeHealthTestEvent("OnMainMenuEnter"),
    OnCreatePlayer = smbRuntimeHealthTestEvent("OnCreatePlayer"),
    OnPlayerUpdate = smbRuntimeHealthTestEvent("OnPlayerUpdate"),
    OnServerCommand = smbRuntimeHealthTestEvent("OnServerCommand"),
    OnPlayerDeath = smbRuntimeHealthTestEvent("OnPlayerDeath"),
}
