#include <Geode/Geode.hpp>
#include <Geode/modify/PlayLayer.hpp>
#include <Geode/modify/CCParticleSystem.hpp>
#include <Geode/modify/CCParticleSystemQuad.hpp>
#include <Geode/modify/CCMotionStreak.hpp>

using namespace geode::prelude;

namespace {
    // Settings are cached so the per-frame hooks never touch the settings system.
    struct Config {
        bool forceLDM = true;
        bool disableParticles = false;
        int64_t particleLimit = 30;
        bool hideTrail = false;
        int64_t fpsCap = 0;
    } g_cfg;

    void loadConfig() {
        auto mod = Mod::get();
        g_cfg.forceLDM = mod->getSettingValue<bool>("force-ldm");
        g_cfg.disableParticles = mod->getSettingValue<bool>("disable-particles");
        g_cfg.particleLimit = mod->getSettingValue<int64_t>("particle-limit");
        g_cfg.hideTrail = mod->getSettingValue<bool>("hide-trail");
        g_cfg.fpsCap = mod->getSettingValue<int64_t>("fps-cap");
    }

    // True while a level (or an editor playtest) is running. Menus are left untouched.
    bool inGameplay() {
        return GJBaseGameLayer::get() != nullptr;
    }
}

$on_mod(Loaded) {
    loadConfig();
    listenForSettingChanges("force-ldm", [](bool) { loadConfig(); });
    listenForSettingChanges("disable-particles", [](bool) { loadConfig(); });
    listenForSettingChanges("particle-limit", [](int64_t) { loadConfig(); });
    listenForSettingChanges("hide-trail", [](bool) { loadConfig(); });
    listenForSettingChanges("fps-cap", [](int64_t) { loadConfig(); });
}

// ---------------------------------------------------------------------------
// Particles
// ---------------------------------------------------------------------------
class $modify(ROParticleSystem, CCParticleSystem) {
    void update(float dt) {
        if (!inGameplay()) {
            CCParticleSystem::update(dt);
            return;
        }

        unsigned int limit = m_uTotalParticles;
        if (g_cfg.disableParticles) {
            limit = 0;
        } else if (g_cfg.particleLimit > 0) {
            limit = std::min<unsigned int>(limit, static_cast<unsigned int>(g_cfg.particleLimit));
        }

        if (limit == m_uTotalParticles) {
            CCParticleSystem::update(dt);
            return;
        }

        // The emit loop in update() only adds while count < total, so lowering the
        // total for the duration of this call caps emission without reallocating
        // buffers. Existing particles keep aging and die normally, so emitters with
        // auto-remove still clean themselves up.
        unsigned int original = m_uTotalParticles;
        m_uTotalParticles = limit;
        CCParticleSystem::update(dt);
        m_uTotalParticles = original;
    }
};

class $modify(ROParticleSystemQuad, CCParticleSystemQuad) {
    void draw() {
        if (g_cfg.disableParticles && inGameplay()) return;
        CCParticleSystemQuad::draw();
    }
};

// ---------------------------------------------------------------------------
// Player trail
// ---------------------------------------------------------------------------
class $modify(ROMotionStreak, CCMotionStreak) {
    void draw() {
        if (g_cfg.hideTrail && inGameplay()) return;
        CCMotionStreak::draw();
    }
};

// ---------------------------------------------------------------------------
// Level setup: Low Detail Mode and FPS cap
// ---------------------------------------------------------------------------
class $modify(ROPlayLayer, PlayLayer) {
    struct Fields {
        bool changedLDM = false;
        bool originalLDM = false;
        double originalInterval = 0.0;
    };

    bool init(GJGameLevel* level, bool useReplay, bool dontCreateObjects) {
        if (g_cfg.forceLDM && level && !level->m_lowDetailModeToggled) {
            m_fields->changedLDM = true;
            m_fields->originalLDM = level->m_lowDetailModeToggled;
            level->m_lowDetailModeToggled = true;
        }

        if (!PlayLayer::init(level, useReplay, dontCreateObjects)) return false;

        if (g_cfg.fpsCap > 0) {
            auto director = CCDirector::sharedDirector();
            m_fields->originalInterval = director->getAnimationInterval();
            director->setAnimationInterval(1.0 / static_cast<double>(g_cfg.fpsCap));
        }
        return true;
    }

    void onQuit() {
        // Put the player's own per-level LDM choice back so it is not saved as changed.
        if (m_fields->changedLDM && m_level) {
            m_level->m_lowDetailModeToggled = m_fields->originalLDM;
            m_fields->changedLDM = false;
        }
        if (m_fields->originalInterval > 0.0) {
            CCDirector::sharedDirector()->setAnimationInterval(m_fields->originalInterval);
            m_fields->originalInterval = 0.0;
        }
        PlayLayer::onQuit();
    }
};
