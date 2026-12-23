<template>
  <div class="device">
    <div class="header-row">
      <button @click="$router.push('/')" class="btn small back-btn"><svg class="back-arrow" viewBox="0 0 24 24" aria-hidden="true"><path d="M20 11H7.83l5.59-5.59L12 4l-8 8 8 8 1.41-1.41L7.83 13H20v-2z"/></svg></button>
      <h2>{{ displayName }}</h2>
      <span v-if="pageReady && isBlock" class="status-tag" :class="isOnline ? 'online' : 'offline'">
        {{ isOnline ? 'онлайн' : 'офлайн' }}
      </span>
      <HeaderActions>
        <button v-if="pageReady && isBlock && supportsFirmwareUpdates(device?.mainFirmwareVersion)" type="button" role="menuitem" aria-haspopup="dialog"
          @click="sharingDialog = 'firmware'">
          <DeviceSharingIcon kind="firmware" class="menu-icon" />
          Проверить обновления
        </button>
        <button v-if="pageReady && canManageAccess && (isBlock || device?.deviceType === 'INDIVIDUAL_SENSOR')" type="button" role="menuitem" aria-haspopup="dialog" @click="sharingDialog = 'location'">
          <DeviceSharingIcon kind="location" class="menu-icon" />
          Местоположение
        </button>
        <button v-if="pageReady && accessList.length" type="button" role="menuitem" aria-haspopup="dialog" @click="sharingDialog = 'access'">
          <DeviceSharingIcon kind="access" class="menu-icon" />
          Доступ
        </button>
        <button v-if="pageReady && canInvite" type="button" role="menuitem" aria-haspopup="dialog" @click="sharingDialog = 'invite'">
          <DeviceSharingIcon kind="invite" class="menu-icon" />
          Приглашение
        </button>
      </HeaderActions>
    </div>
    <div class="device-id">
      ID: {{ chipId }}<span v-if="firmwareVersions"> · Версия ПО {{ firmwareVersions }}</span>
    </div>
    <DeviceLocationDialog v-if="sharingDialog === 'location'" :chip-id="chipId" :block="isBlock" @close="sharingDialog = null" />
    <FirmwareUpdateDialog v-if="sharingDialog === 'firmware'" :key="chipId" :chip-id="chipId" @close="sharingDialog = null" />

    <PageLoadState v-if="!pageReady" :error="pageError" @retry="loadPage" />
    <template v-else>
    <DeviceNameField v-if="canEditDisplayName" :name="editableName" @save="saveName" />

    <!-- Оплата блока: срок один на всех, кто имеет доступ, и он общий, а не «мой». -->
    <div v-if="isBlock" class="pay-line" :class="payClass">{{ paymentText(payment) }}</div>

    <!-- Admin trust (main menu of the owner): visible on both sides. -->
    <div v-if="adminTrusted" class="trust-line">
      Владелец <b>{{ device.ownerUsername }}</b> дал администраторам полный доступ: управление,
      настройки и доступы открыты.
    </div>
    <div v-else-if="ownerGrantedAdmins" class="trust-line">
      <b>Администратор имеет полный доступ</b> к этому устройству. Отозвать — в меню на главной странице.
    </div>

    <!-- Закрытый блок: состояние, графики и настройки недоступны до оплаты. -->
    <section v-if="isBlock && payment && !payment.paid" class="section paywall">
      <h3>Блок закрыт</h3>
      <p class="paywall-text">
        <template v-if="!payment.started">
          Срок оплаты ещё не запущен. Он начнётся автоматически, когда вы подтвердите
          владение блоком парой «ID + ключ» с комплектного листа.
        </template>
        <template v-else>
          {{ paymentText(payment) }}. Управление, настройки и статистика блока откроются
          после оплаты. Вопросы — продавцу.
        </template>
      </p>
    </section>

    <!-- Приглашение: доступ выдаётся по одноразовой ссылке, оплата для этого не нужна. -->
    <DeviceSharingDialog v-if="canInvite" kind="invite" title="Приглашение" :open="sharingDialog === 'invite'" @close="sharingDialog = null">
      <div class="section-head invite-create-head">
        <select v-model="inviteAccessRole" class="role-select">
          <option value="USER">с управлением</option>
          <option value="VIEWER">только чтение</option>
        </select>
        <button class="btn small" @click="makeInvite" :disabled="inviteBusy">
          {{ inviteBusy ? '...' : 'Создать ссылку' }}
        </button>
      </div>
      <div v-if="inviteError" class="invite-error">{{ inviteError }}</div>
      <div v-if="lastInvite" class="invite-box">
        <div class="invite-link">{{ inviteUrl(lastInvite.token) }}</div>
        <div class="invite-note">Ссылка одноразовая, действует до {{ fmtDate(lastInvite.expiresAt) }}.
          Отправьте её тому, кому нужен доступ{{ lastInvite.accessRole === 'VIEWER' ? ' только на чтение' : '' }}.</div>
        <button class="btn small" @click="copyInvite(lastInvite.token)">Скопировать</button>
      </div>
      <div v-if="invites.length" class="invite-list">
        <div class="invite-row" v-for="i in invites" :key="i.id">
          <button v-if="i.acceptedAt" class="invite-delete" :disabled="clearBusy || inviteDeleteBusy === i.id" title="Удалить запись о принятом приглашении" :aria-label="`Удалить принятое приглашение ${i.token.slice(0, 8)}`" @click="deleteAcceptedInvite(i)">
            <svg viewBox="0 0 24 24" width="18" height="18" fill="currentColor" aria-hidden="true"><path d="M6 19c0 1.1.9 2 2 2h8c1.1 0 2-.9 2-2V7H6v12zM19 4h-3.5l-1-1h-5l-1 1H5v2h14V4z" /></svg>
          </button>
          <code class="invite-token">{{ i.token.slice(0, 8) }}…</code>
          <span class="invite-state" :class="i.usable ? 'ok' : 'no'">
            <template v-if="i.usable">до {{ fmtDate(i.expiresAt) }}</template>
            <template v-else-if="i.acceptedAt">принято<span v-if="i.acceptedBy"> ({{ i.acceptedBy }})</span></template>
            <template v-else>отозвано</template>
          </span>
          <span class="invite-role">{{ i.accessRole === 'VIEWER' ? 'чтение' : 'управление' }}</span>
          <button v-if="i.usable" class="btn small danger" @click="dropInvite(i)">Отозвать</button>
        </div>
        <div class="invite-cleanup">
          <button
            v-if="removableInvites.length"
            class="btn small secondary"
            :disabled="clearBusy"
            @click="clearFinished"
          >
            {{ clearBusy ? '...' : `Очистить завершённые (${removableInvites.length})` }}
          </button>
          <button
            v-if="invites.length"
            class="btn small danger"
            :disabled="clearBusy"
            title="Удалить все ссылки, включая те, что ещё работают"
            @click="clearEverything"
          >
            Удалить все ({{ invites.length }})
          </button>
        </div>
      </div>
    </DeviceSharingDialog>

    <!-- Ключ для комплектного листа: его копирует админ и отдаёт покупателю вместе с устройством. -->
    <section v-if="auth.user?.role === 'ADMIN'" class="section">
      <div class="section-head">
        <h3>Ключ для комплектного листа</h3>
        <button class="btn small" @click="toggleKey" :disabled="keyBusy">{{ keyBusy ? '...' : (deviceKey ? 'Скрыть' : 'Показать') }}</button>
      </div>
      <div v-if="deviceKey" class="invite-box">
        <div class="invite-link">ID {{ device.chipId }} · ключ {{ deviceKey }}</div>
        <div class="invite-note">Распечатайте на листе, который едет в комплекте с {{ device?.deviceType === 'INDIVIDUAL_SENSOR' ? 'датчиком' : 'блоком' }}.
          Покупатель введёт эту пару при регистрации.</div>
        <div class="invite-actions">
          <button class="btn small" @click="copyKey">Скопировать</button>
          <button class="btn small danger" @click="regenKey">Перевыпустить</button>
        </div>
      </div>
    </section>

    <!-- Кто ещё имеет доступ к этому устройству и на каких условиях. -->
    <DeviceSharingDialog v-if="accessList.length" kind="access" title="Доступ" :open="sharingDialog === 'access'" @close="sharingDialog = null">
      <p v-if="adminLocked" class="muted admin-locked">
        У устройства есть владелец ({{ device.ownerUsername }}): управлять им, его настройками и
        доступом может только владелец. Админу остаются просмотр и сервисные операции.
      </p>
      <div class="relay-card access-card">
        <div class="access-entry" v-for="a in accessList" :key="a.userId">
          <span class="access-who">
            {{ a.username }} — {{ accessRoleLabel(a.accessRole) }}<span v-if="a.userId === auth.user?.id" class="access-self"> (вы)</span>
          </span>
          <!-- The owner's row has no actions: ownership moves only through the admin page. -->
          <div v-if="canManageAccess && a.userId !== auth.user?.id && a.accessRole !== 'OWNER'" class="access-actions">
            <button class="btn small" @click="swapAccessRole(a)">
              {{ a.accessRole === 'VIEWER' ? 'дать управление' : 'оставить на чтение' }}
            </button>
            <button class="btn small danger" @click="revokeAccess(a)">Отозвать</button>
          </div>
        </div>
      </div>
    </DeviceSharingDialog>

    <template v-if="device?.deviceType === 'BLOCK'">
      <label v-if="isAdmin" class="t-item vacc-toggle">
        <input type="checkbox" :checked="!isVaccHidden(chipId)" @change="onVaccChange($event.target.checked)" />
        показывать Vacc (напряжение аккумулятора)
      </label>
      <section class="section">
        <h3>Телеметрия блока</h3>
        <div class="telemetry-row" v-if="blockTelemetry">
          <span class="t-item">Уровень сигнала RSSI роутера: <b>{{ blockTelemetry.rssiR }}</b> dBm</span>
          <span class="t-item">Vbat: <b>{{ blockTelemetry.vbat?.toFixed(2) }}</b> В</span>
          <span class="t-item" v-if="showVacc">Vacc: <b>{{ blockTelemetry.vacc?.toFixed(2) }}</b> В</span>
          <span class="t-item" v-if="blockTelemetry?.time">Время: <b>{{ fmtEventTimeWithZone(blockTelemetry.time, device?.tzOffsetMinutes) }}</b></span>
        </div>
        <div class="telemetry-row muted" v-else>нет данных</div>
      </section>
    </template>

    <section class="section" v-if="device?.deviceType === 'BLOCK' && !blockClosed">
      <h3>
        <span class="editable" @click="toggleStats">Статистика блока {{ showStats ? '▾' : '▸' }}</span>
      </h3>
      <template v-if="showStats">
        <div class="range-select">
          <button v-for="r in ranges" :key="r.label" class="btn small" :class="{ active: range === r.value }" @click="setRange(r.value)">{{ r.label }}</button>
          <button class="btn small" :class="{ active: range === 'custom' }" @click="showCustom = !showCustom">{{ showCustom ? 'Скрыть' : 'Свой период' }}</button>
        </div>
        <div v-if="showCustom" class="custom-range">
          <label>С <input v-model="customFrom" type="datetime-local" /></label>
          <label>По <input v-model="customTo" type="datetime-local" /></label>
          <span class="zone-label">{{ zoneLabel(device?.tzOffsetMinutes) }}</span>
          <button class="btn small" @click="applyCustom">Применить</button>
        </div>
        <RangeTimeline
          v-if="baseFromMs != null && baseToMs != null && baseToMs > baseFromMs"
          :from="baseFromMs"
          :to="baseToMs"
          :selection="selection"
          :zone-offset="device?.tzOffsetMinutes"
          @shift="shiftBlockRange"
          @update:selection="applyBlockTimelineRange"
        />
        <div class="range-hint">Выделите период на графике мышью или пальцем</div>
        <div class="stats-summary" v-if="statusStatsData.length">
          <span>Отключений (&gt;60&nbsp;c): {{ statusSummary.outages }}</span>
          <span>Микросрывов (≤60&nbsp;c): {{ statusSummary.micro }}</span>
          <span v-if="statusSummary.longest">Самое длительное: {{ formatDuration(statusSummary.longest) }}</span>
          <span v-if="statusSummary.ongoing" class="ongoing">Связь не восстановлена</span>
        </div>
        <div class="chart-section" v-if="blockStatsData.length">
          <h4>Уровень сигнала RSSI роутера, дБм</h4>
          <LineChart :labels="timeLabels" :datasets="[{ label: 'Уровень сигнала RSSI роутера', data: blockStatsData.map(d => d.rssiR), color: '#3498db' }]" unit="дБм" :zone-offset="device?.tzOffsetMinutes" :downtimes="downtimes" :offline="offlineIntervals" :y-bands="RSSI_BANDS" :y-min="blockRssiY.min" :y-max="blockRssiY.max" :x-min="statsXMin" :x-max="statsXMax" selectable @select-range="applyBlockRange" />
        </div>
        <div class="chart-section" v-if="blockStatsData.length">
          <h4>Батарейка, В</h4>
          <LineChart :labels="vbatStatsData.map(d => d.time)" :datasets="[{ label: 'Батарейка', data: vbatStatsData.map(d => d.vbat), color: '#2ecc71' }]" unit="В" :zone-offset="device?.tzOffsetMinutes" :downtimes="downtimes" :offline="offlineIntervals" :y-min="0" :y-max="3.5" :y-step="0.5" :x-min="statsXMin" :x-max="statsXMax" selectable @select-range="applyBlockRange" />
        </div>
        <div class="chart-section" v-if="showVacc && blockStatsData.length">
          <h4>Аккумулятор, В</h4>
          <LineChart :labels="timeLabels" :datasets="[{ label: 'Аккумулятор', data: blockStatsData.map(d => d.vacc), color: '#f39c12' }]" unit="В" :zone-offset="device?.tzOffsetMinutes" :downtimes="downtimes" :offline="offlineIntervals" :y-min="0" :y-max="25" :y-step="5" :x-min="statsXMin" :x-max="statsXMax" selectable @select-range="applyBlockRange" />
        </div>
        <div class="chart-section" v-if="statusStatsData.length">
          <h4>Статус</h4>
          <LineChart :labels="statusTimeLabels" :datasets="[{ label: 'онлайн', data: statusStatsData.map(d => d.status === 'online' ? 1 : 0), color: '#2ecc71', fill: true, stepped: true }]" :zone-offset="device?.tzOffsetMinutes" :downtimes="downtimes" :offline="offlineIntervals" :continuous="true" :y-min="0" :y-max="1" :y-step="1" :y-tick-map="{ 0: 'офлайн', 1: 'онлайн' }" :x-min="statsXMin" :x-max="statsXMax" selectable @select-range="applyBlockRange" />
        </div>
        <div class="empty small" v-if="!blockStatsData.length && !statusStatsData.length">Нет данных за выбранный период</div>
      </template>
    </section>

    <section class="section">
      <h3>Каналы управления</h3>
      <div v-if="relays.length" class="relay-tabs" role="tablist" aria-label="Каналы управления">
        <button
          v-for="number in relayTabNumbers"
          :key="number"
          type="button"
          role="tab"
          class="relay-tab"
          :class="[relayTabStatus(number), { active: activeRelayNumber === number }]"
          :aria-selected="activeRelayNumber === number"
          @click="activeRelayNumber = number"
        >R{{ number }}</button>
      </div>
      <div class="relay-list">
        <div v-if="activeRelay" class="relay-card channel-card">
          <div class="relay-top">
            <span class="dot" :class="relayDotClass(activeRelay)">{{ isRelayQuestion(activeRelay) ? '?' : '' }}</span>
            <span class="relay-name">{{ activeRelay.name?.trim() || `R${activeRelay.relayNumber}` }}</span>
          </div>
          <div class="relay-type">
            <strong>{{ relayTypeTitle(activeRelay) }}</strong>
            <span v-if="relayTypeDetails(activeRelay)" class="relay-type-comment">{{ relayTypeDetails(activeRelay) }}</span>
          </div>
          <div v-if="activeRelay.activity && relayLastText(activeRelay)" class="relay-last-time">
            {{ relayLastText(activeRelay) }}
          </div>
          <div class="relay-actions">
            <button
              v-if="canControl"
              type="button"
              role="switch"
              class="relay-switch"
              :class="{ on: !!activeRelay.state }"
              :aria-checked="!!activeRelay.state"
              :aria-label="`${activeRelay.name || `Канал R${activeRelay.relayNumber}`}: ${activeRelay.state ? 'включен' : 'выключен'}`"
              :disabled="busy===activeRelay.id || !activeRelay.activity || !isOnline"
              @click.stop="toggle(activeRelay, activeRelay.state ? 0 : 1)"
            >
              <span class="relay-switch-label">{{ activeRelay.state ? 'ВКЛ' : 'ВЫКЛ' }}</span>
              <span class="relay-switch-thumb"></span>
            </button>
            <button v-if="canControl" @click.stop="openRelaySettings(activeRelay)" class="btn small ghost relay-settings" :disabled="!isOnline">Настройки</button>
          </div>
          <div class="relay-stats">
            <button @click.stop="toggleRelayStats(activeRelay)" class="btn small ghost">
              {{ relayStatsOpen[activeRelay.relayNumber] ? 'Скрыть' : 'Статистика' }} {{ relayStatsOpen[activeRelay.relayNumber] ? '▾' : '▸' }}
            </button>
          </div>
          <div v-if="relayStatsOpen[activeRelay.relayNumber]" class="relay-stats-panel">
            <div class="range-select">
              <button v-for="rg in ranges" :key="rg.label" class="btn small" :class="{ active: relayRangeVal[activeRelay.relayNumber] === rg.value }" @click.stop="selectRelayRange(activeRelay, rg.value)">{{ rg.label }}</button>
              <button class="btn small" :class="{ active: relayRangeVal[activeRelay.relayNumber] === 'custom' }" @click.stop="relayShowCustom[activeRelay.relayNumber] = !relayShowCustom[activeRelay.relayNumber]">{{ relayShowCustom[activeRelay.relayNumber] ? 'Скрыть' : 'Свой период' }}</button>
            </div>
            <div v-if="relayShowCustom[activeRelay.relayNumber]" class="custom-range">
              <label>С <input @click.stop v-model="relayCustomFrom[activeRelay.relayNumber]" type="datetime-local" /></label>
              <label>По <input @click.stop v-model="relayCustomTo[activeRelay.relayNumber]" type="datetime-local" /></label>
              <span class="zone-label">{{ zoneLabel(device?.tzOffsetMinutes) }}</span>
              <button class="btn small" @click.stop="applyRelayCustom(activeRelay)">Применить</button>
            </div>
            <RangeTimeline
              v-if="relayBaseFromMs[activeRelay.relayNumber] != null && relayBaseToMs[activeRelay.relayNumber] != null && relayBaseToMs[activeRelay.relayNumber] > relayBaseFromMs[activeRelay.relayNumber]"
              :from="relayBaseFromMs[activeRelay.relayNumber]"
              :to="relayBaseToMs[activeRelay.relayNumber]"
              :selection="relaySelection[activeRelay.relayNumber] || null"
              :zone-offset="device?.tzOffsetMinutes"
              @shift="shiftRelayRange(activeRelay, $event)"
              @update:selection="applyRelayTimelineRange(activeRelay, $event)"
            />
            <div class="range-hint">Выделите период на графике мышью или пальцем</div>
            <div class="chart-section" v-if="relayStatsData[activeRelay.relayNumber]?.states?.length" @click.stop>
              <LineChart :labels="relayStatsData[activeRelay.relayNumber].labels" :datasets="[{ label: relayName(activeRelay), data: relayStatsData[activeRelay.relayNumber].states, color: '#f39c12', fill: true, stepped: true }]" :zone-offset="device?.tzOffsetMinutes" :downtimes="downtimes" :offline="offlineIntervals" :continuous="true" :y-min="0" :y-max="1" :y-step="1" :y-tick-map="{ 0: 'выкл', 1: 'вкл' }" :x-min="relayStatsData[activeRelay.relayNumber].startMs" :x-max="relayStatsData[activeRelay.relayNumber].endMs" selectable @select-range="applyRelayRange(activeRelay, $event)" />
            </div>
            <div class="empty small" v-else>Нет переключений за выбранный период</div>
          </div>
        </div>
        <div v-else-if="relays.length" class="empty small">Канал R{{ activeRelayNumber }} не настроен</div>
        <div v-if="!relays.length" class="empty small">Нет каналов</div>
      </div>
    </section>

    <section class="section">
      <h3>{{ device?.deviceType === 'BLOCK' ? 'Датчики блока' : 'Датчик' }}</h3>
      <div v-if="isBlock && sensorTabNumbers.length" class="sensor-tabs relay-tabs" role="tablist" aria-label="Датчики блока">
        <button
          v-for="number in sensorTabNumbers"
          :key="number"
          type="button"
          role="tab"
          class="sensor-tab relay-tab"
          :class="{ active: activeSensorNumber === number, alarm: sensorTabHasAlarm(number) }"
          :aria-selected="activeSensorNumber === number"
          @click="activeSensorNumber = number"
        >S{{ number }}</button>
      </div>
      <div class="sensor-list">
        <div class="sensor-card" v-for="s in displayedSensors" :key="s.id" :class="{ 'block-sensor-card': isBlock }">
          <div class="sensor-top">
            <div class="sensor-title">
              <span class="sensor-name">{{ s.name || '—' }}<span v-if="s.sensorChipId" class="sensor-chip-id"> (ID: {{ s.sensorChipId }})</span></span>
              <span v-if="s.sensorType" class="type-tag">type {{ s.sensorType }}</span>
              <span v-if="isBlock && sensorChannels(s).length" class="sensor-channels">Каналы: {{ sensorChannels(s).join(', ') }}</span>
            </div>
          </div>
          <div class="sensor-card-actions">
            <button @click="openSensor(s)" class="btn small ghost relay-settings">Подробнее</button>
            <button v-if="canControl && device?.deviceType === 'BLOCK' && s.sensorNumber" @click="openSensorSettings(s)" class="btn small ghost relay-settings" :disabled="!isOnline">Настройки</button>
            <button v-else-if="canControl && device?.deviceType === 'INDIVIDUAL_SENSOR'" @click="openIndividualSensorSettings(s)" class="btn small ghost relay-settings">Настройки</button>
          </div>
          <div class="sensor-readings" :class="{ 'sensor-readings-lines': isBlock }">
            <span v-if="s.lastTime" class="reading muted">Получено: {{ fmtEventTimeWithZone(s.lastTime, device?.tzOffsetMinutes) }} <span v-if="s.numMessage != null" class="msg-num">[{{ s.numMessage }}]</span> <span class="ago">({{ fmtAgo(s.lastTime, nowTick) }})</span></span>
            <span v-if="showField(s, 'v0')" class="reading">{{ getLabel(s, 'v0') }}:&nbsp;<span class="reading-value" :class="{ 'threshold-alarm': hasThresholdAlarm(s, 'v0') }"><template v-if="moisturePct(s) != null">{{ moisturePct(s) }}&nbsp;% ({{ s.moistureAdc }}<span v-if="getUnit(s, 'v0') && getUnit(s, 'v0') !== '%'">&nbsp;{{ getUnit(s, 'v0') }}</span>)</template><template v-else>{{ s.moistureAdc }}<span v-if="getUnit(s, 'v0')">&nbsp;{{ getUnit(s, 'v0') }}</span></template></span><span class="pct-color" :style="moistureColor(s) ? { background: moistureColor(s) } : null"></span></span>
            <span v-if="moistureImmersion(s)" class="reading immersion-warning">Проверьте уровень погружения датчика в почву</span>
            <span v-if="showField(s, 'v1')" class="reading">{{ getLabel(s, 'v1') }}:&nbsp;<span class="reading-value" :class="{ 'threshold-alarm': hasThresholdAlarm(s, 'v1') }">{{ s.temperature }}<span v-if="getUnit(s, 'v1')">&nbsp;{{ getUnit(s, 'v1') }}</span></span><span class="pct-color" :style="fieldColor(s, 'v1', s.temperature) ? { background: fieldColor(s, 'v1', s.temperature) } : null"></span></span>
            <span v-if="showField(s, 'v2')" class="reading">{{ getLabel(s, 'v2') }}:&nbsp;<span class="reading-value" :class="{ 'threshold-alarm': hasThresholdAlarm(s, 'v2') }">{{ s.humidity }}<span v-if="getUnit(s, 'v2')">&nbsp;{{ getUnit(s, 'v2') }}</span></span><span class="pct-color" :style="fieldColor(s, 'v2', s.humidity) ? { background: fieldColor(s, 'v2', s.humidity) } : null"></span></span>
            <span v-if="showField(s, 'v3')" class="reading">{{ getLabel(s, 'v3') }}:&nbsp;<span class="reading-value" :class="{ 'threshold-alarm': hasThresholdAlarm(s, 'v3') }">{{ s.light }}<span v-if="getUnit(s, 'v3')">&nbsp;{{ getUnit(s, 'v3') }}</span></span><span class="pct-color" :style="fieldColor(s, 'v3', s.light) ? { background: fieldColor(s, 'v3', s.light) } : null"></span></span>
            <span v-if="s.battery != null" class="reading">Батарейка:&nbsp;{{ s.battery }}&nbsp;В</span>
            <span v-if="s.rssi != null" class="reading">Уровень сигнала RSSI блока:&nbsp;{{ s.rssi }}&nbsp;дБм</span>
            <span v-if="s.power != null" class="reading">Power:&nbsp;{{ s.power }}</span>
            <span v-if="!hasAnyData(s)" class="reading muted">нет данных</span>
          </div>
          <div class="sensor-config" v-if="sensorConfigText(s)">
            <span class="reading muted">{{ sensorConfigText(s) }}</span>
          </div>
        </div>
        <div v-if="isBlock && !sensorTabNumbers.length" class="empty small">Нет зарегистрированных датчиков</div>
        <div v-else-if="isBlock && !activeSensor" class="empty small">Нет данных датчика S{{ activeSensorNumber }}</div>
        <div v-else-if="!isBlock && !sensors.length" class="empty small">Нет данных датчика</div>
      </div>
    </section>

    <!-- Оплата: админ назначает план конкретному блоку или отменяет все регистрации. -->
    <section v-if="isAdmin && isBlock" class="section">
      <div class="section-head">
        <h3>Оплата блока</h3>
      </div>
      <div class="pay-admin-row">
        <label>
          Срок, дней
          <input v-model="planDays" type="number" min="1" placeholder="напр. 365" />
        </label>
        <label class="opt">
          <input type="checkbox" v-model="planUnlimited" /> бессрочно
        </label>
        <button class="btn small" @click="savePlan" :disabled="planBusy">
          {{ planBusy ? '...' : 'Назначить план' }}
        </button>
      </div>
      <div class="pay-admin-row">
        <label>
          Продлить, дней
          <input v-model="extendDays" type="number" min="1" placeholder="напр. 30" />
        </label>
        <button class="btn small" @click="doExtend" :disabled="planBusy || !extendDays">
          {{ planBusy ? '...' : 'Продлить' }}
        </button>
        <button class="btn small danger" @click="doReset" :disabled="planBusy">Отменить все регистрации</button>
      </div>
      <div class="invite-note">
        Отмена регистраций снимает доступы и отзывает живые ссылки, а отсчёт обнуляет:
        срок снова пойдёт с первого подтверждения «ID + ключ» по этому же плану.
      </div>
      <div v-if="planError" class="invite-error">{{ planError }}</div>
    </section>

    </template>
  </div>
</template>

<script setup>
import DeviceSharingDialog from '../components/DeviceSharingDialog.vue'
import DeviceSharingIcon from '../components/DeviceSharingIcon.vue'
import DeviceLocationDialog from '../components/DeviceLocationDialog.vue'
import HeaderActions from '../components/HeaderActions.vue'
import FirmwareUpdateDialog from '../components/FirmwareUpdateDialog.vue'
import PageLoadState from '../components/PageLoadState.vue'
import DeviceNameField from '../components/DeviceNameField.vue'
import { ref, computed, watch, onMounted, onBeforeUnmount } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { getDevice, getDeviceRelays, getDeviceSensors, getDeviceRegisteredSensors, api, getDeviceStatuses, getBlockTelemetry, getDeviceStatusLog, getRelayTelemetry, getServerUptimeHistory, listInvites, createInvite, revokeInvite, deleteInvite, clearFinishedInvites, clearAllInvites, listDeviceAccess, grantDeviceAccess, revokeDeviceAccess, getDeviceKey, regenerateDeviceKey, getDevicePayment, setDevicePayment, extendDevicePayment, resetDeviceRegistrations, getMoistureScale, getSensorScales, listAlarms } from '../api/auth'
import { getBlockName, setBlockName, getIndividualName, setIndividualName, getFieldName, getFieldUnit, isFieldHidden, isVaccHidden, setVaccVisible } from '../store/settings'
import { fmtEventTimeWithZone, fmtAgo, zoneLabel, msToZoneInput, zoneInputToMs, fmtMeasurementInterval } from '../utils/datetime'
import { computeDowntimes } from '../utils/uptime'
import { formatFirmwareVersions, supportsFirmwareUpdates } from '../utils/firmware'
import { onWsMessage, pushNotification, connectWs } from '../store/notifications'
import { auth, rememberDeviceAccess, rememberDeviceOwner, rememberPayment, isDevicePaid, canControlRole, isOwnerRole } from '../store/auth'
import { loadCalibration, calibrationFor } from '../store/calibration'
import { adcToPercent, immersionWarning } from '../utils/moisture'
import { moistureScaleColor, sensorScaleColor } from '../utils/gradient'
import { RSSI_BANDS, rssiBounds } from '../utils/rssi'
import { paymentText } from '../utils/payment'
import { batteryLabel, batteryWarningV } from '../utils/battery'
import { alarmState } from '../store/alarms'
import LineChart from '../components/LineChart.vue'
import RangeTimeline from '../components/RangeTimeline.vue'

const route = useRoute()
const pageReady = ref(false)
const pageError = ref('')
const router = useRouter()
const chipId = route.params.chipId
const device = ref(null)
const relays = ref([])
const relayTabNumbers = Array.from({ length: 8 }, (_, index) => index + 1)
const activeRelayNumber = ref(1)
const activeRelay = computed(() => relays.value.find(r => Number(r.relayNumber) === activeRelayNumber.value) || null)
const sensorTabNumbers = computed(() => [...new Set(registeredSensors.value
  .map(sensor => Number(sensor.slot))
  .filter(slot => Number.isInteger(slot) && slot >= 1 && slot <= 8))].sort((a, b) => a - b))
const activeSensorNumber = ref(1)
const lastEvents = ref({})
const sensors = ref([])
const activeThresholdAlarms = ref(new Map())
/** Шкалы-градиенты влажности по chipId сенсора (для цветной индикации). */
const moistureScales = ref({})
/** Шкалы-градиенты полей v1/v2/v3 по chipId сенсора. */
const fieldScales = ref({})
const registeredSensors = ref([])
const busy = ref(null)
const pendingRelays = ref({})
const showStats = ref(false)
const blockTelemetry = ref(null)
const blockStatsData = ref([])
const blockRssiY = computed(() => rssiBounds(blockStatsData.value.map(d => d.rssiR)))
const statusStatsData = ref([])
const statusIntervals = ref([])
const timeLabels = ref([])
const statusTimeLabels = ref([])
const statsXMax = ref(null)
const statsXMin = ref(null)
const statusesMap = ref({})

// Строки телеметрии с реальным Vbat (нулевые заглушки в начале бурстов исключаем).
const vbatStatsData = computed(() => blockStatsData.value.filter(d => d.vbat > 0))

const range = ref('24h')
const showCustom = ref(false)
const customFrom = ref('')
const customTo = ref('')
const baseFromMs = ref(null)
const baseToMs = ref(null)
const selection = ref(null)
const downtimes = ref([])

function rangeDurationMs(r) {
  const num = parseInt(r)
  const unit = r.slice(-1)
  return unit === 'h' ? num * 3600000 : num * 86400000
}

function presetWindowMs(r) {
  const to = Date.now()
  return { from: to - rangeDurationMs(r), to }
}

function ensureBlockBase() {
  if (selection.value || baseFromMs.value != null) return
  const w = presetWindowMs(range.value === 'custom' ? '24h' : range.value)
  baseFromMs.value = w.from
  baseToMs.value = w.to
}

const activeFromMs = computed(() => selection.value?.from ?? baseFromMs.value)
const activeToMs = computed(() => selection.value?.to ?? baseToMs.value)

// Интервалы, когда устройство было офлайн (из статус-лога: offline → следующий online).
const offlineIntervals = computed(() => {
  const rows = statusStatsData.value
  if (!rows.length) return []
  const out = []
  let start = null
  for (let i = 0; i < rows.length; i++) {
    const r = rows[i]
    if (r.status === 'offline') {
      if (start == null) start = r.time
    } else if (start != null) {
      out.push({ from: start, to: r.time })
      start = null
    }
  }
  if (start != null && rows[rows.length - 1].time !== start) out.push({ from: start, to: rows[rows.length - 1].time })
  else if (start != null) out.push({ from: start, to: rows[rows.length - 1].time })
  return out
})
const ranges = [
  { label: '3ч', value: '3h' },
  { label: '24ч', value: '24h' },
  { label: '3д', value: '3d' },
  { label: '7д', value: '7d' },
]
const relayTypeNames = [
  { value: 0, code: 'TIME', label: 'по времени' },
  { value: 1, code: 'S_ONE', label: 'от датчика — по превышению одного порога' },
  { value: 2, code: 'S_LOW', label: 'от датчика — вкл. по нижнему, выкл. по верхнему' },
  { value: 3, code: 'S_HIGH', label: 'от датчика — вкл. по верхнему, выкл. по нижнему' },
]
const lastEventsByRelay = ref({})

function relayTypeTitle(r) {
  if (r?.activity !== true) return 'неактивен'
  const t = relayTypeNames.find(x => x.code === (r?.typeEnum || '').toUpperCase())
  return t ? t.label : (r?.typeEnum || 'НЕИЗВ')
}

function relaySensor(r) {
  return sensors.value.find(s => String(s.sensorChipId ?? s.chipId) === String(r?.sensorId))
}

function relayTime(value) {
  if (value == null || value === '') return ''
  const text = String(value).trim()
  if (text.startsWith('24:')) return ''
  if (/^\d+$/.test(text)) {
    const minutes = Number(text)
    if (minutes >= 1440) return ''
    return `${String(Math.floor(minutes / 60)).padStart(2, '0')}:${String(minutes % 60).padStart(2, '0')}`
  }
  return text.includes(':') ? text.slice(0, 5) : text
}

function relayLimitText(r, value) {
  if (value == null || value === '') return ''
  const sensor = relaySensor(r)
  if (!sensor) return String(value)
  if ((sensor.sensorType ?? 0) === 0 && (r.dataType ?? 0) === 0) {
    const cal = calibrationFor(Number(sensor.sensorChipId ?? sensor.chipId))
    const percent = cal ? adcToPercent(Number(value), cal) : null
    return percent == null ? `${value}${getFieldUnit(sensor.sensorType, 'v0') ? ` ${getFieldUnit(sensor.sensorType, 'v0')}` : ''}` : `${Math.round(percent)}%`
  }
  const field = `v${r.dataType ?? 0}`
  const unit = getFieldUnit(sensor.sensorType, field)
  return `${value}${unit ? ` ${unit}` : ''}`
}

function relayTypeDetails(r) {
  if (!r || r.activity !== true) return ''
  const type = String(r.typeEnum || '').toUpperCase()
  if (type === 'TIME') {
    const parts = []
    const main = relayTime(r.mainTime)
    const mainDuration = Number(r.durationMain)
    if (main) parts.push(`${main}${mainDuration > 0 ? ` (${mainDuration} мин)` : ''}`)
    const extra = relayTime(r.extraTime)
    const extraDuration = Number(r.durationExtra)
    if (extra) parts.push(`${extra}${extraDuration > 0 ? ` (${extraDuration} мин)` : ''}`)
    const interval = Number(r.intervalH)
    if (interval > 0) parts.push(`через ${interval} ч`)
    return parts.join(' ')
  }
  if (type === 'S_ONE') {
    const parts = []
    const limit = relayLimitText(r, r.oneLimit)
    if (limit) parts.push(`Порог - Влажность почвы: ${limit}${Number(r.durationMain) > 0 ? ` (${Number(r.durationMain)} мин)` : ''}`)
    const start = relayTime(r.startTime)
    const finish = relayTime(r.finishTime)
    if (start && finish) parts.push(`запрет ${start}-${finish}`)
    return parts.join(', ')
  }
  if (type === 'S_LOW' || type === 'S_HIGH') {
    const parts = []
    const sensor = relaySensor(r)
    const field = `v${r.dataType ?? 0}`
    const parameter = sensor ? getFieldName(sensor.sensorType, field) : ''
    const low = relayLimitText(r, r.lowLimit)
    const high = relayLimitText(r, r.highLimit)
    if (parameter && (low || high)) parts.push(`Порог - ${parameter}: ${low}${low && high ? ' – ' : ''}${high}`)
    if (r.timerEnabled === true && Number(r.durationMain) > 0) parts.push(`таймер ${Number(r.durationMain)} мин`)
    return parts.join(', ')
  }
  return ''
}

function lastEvent(r) {
  return lastEventsByRelay.value?.[String(r?.relayNumber)] || null
}

function relayLastState(r) {
  return lastEvent(r)?.state != null ? (lastEvent(r).state ? 'Вкл' : 'Выкл') : (r.state ? 'Вкл' : 'Выкл')
}

function isRelayPending(r) {
  return pendingRelays.value[String(r.relayNumber)] != null
}

function isRelayQuestion(r) {
  return r.activity && (isRelayPending(r) || !isOnline.value)
}

function relayDotClass(r) {
  if (!r.activity) return 'inactive'
  const pending = pendingRelays.value[String(r.relayNumber)]
  if (pending) return pending.state ? 'pending pending-on' : 'pending pending-off'
  if (!isOnline.value) return r.state ? 'pending pending-on' : 'pending pending-off'
  return r.state ? 'on' : 'off'
}

function relayTabStatus(number) {
  const relay = relays.value.find(r => Number(r.relayNumber) === number)
  if (!relay || !relay.activity) return 'inactive'
  if (isRelayPending(relay)) return 'pending'
  return relay.state ? 'on' : 'off'
}

function relayLastText(r) {
  const ev = lastEvent(r)
  if (!ev?.time) return ''
  return `${ev.state ? 'вкл' : 'выкл'} в ${fmtEventTimeWithZone(ev.time, device.value?.tzOffsetMinutes)}`
}

async function loadLastEvents() {
  try {
    const events = await getRelayTelemetry(Number(chipId))
    const byRelay = {}
    for (const e of events) {
      const key = String(e.relayNumber)
      if (!byRelay[key]) byRelay[key] = []
      byRelay[key].push(e)
    }
    const map = {}
    for (const [key, list] of Object.entries(byRelay)) {
      list.sort((a, b) => new Date(a.time) - new Date(b.time))
      let lastSwitch = null
      for (let i = 1; i < list.length; i++) {
        if (list[i].state !== list[i - 1].state) {
          lastSwitch = { time: list[i].time, state: list[i].state }
        }
      }
      if (lastSwitch) map[key] = lastSwitch
    }
    lastEventsByRelay.value = map
  } catch { /* ignore */ }
}

const relayStatsOpen = ref({})
const relayShowCustom = ref({})
const relayRangeVal = ref({})
const relayCustomFrom = ref({})
const relayCustomTo = ref({})
const relayBaseFromMs = ref({})
const relayBaseToMs = ref({})
const relaySelection = ref({})
const relayStatsData = ref({})
const relayFollowsNow = {}
const relayStatsRequests = new Map()

function relayName(r) {
  return r?.name ? `${r.name}` : `R${r.relayNumber}`
}

function openRelaySettings(r) {
  if (!canControl.value) return
  if (!isOnline.value) {
    pushNotification('Блок оффлайн — настройка канала недоступна', 'warn')
    return
  }
  saveDevicePosition({ relayNumber: r.relayNumber })
  router.push(`/device/${chipId}/relay/${r.relayNumber}`)
}

function relayActiveFrom(rn) {
  return relaySelection.value[rn]?.from ?? relayBaseFromMs.value[rn] ?? null
}

function relayActiveTo(rn) {
  return relaySelection.value[rn]?.to ?? relayBaseToMs.value[rn] ?? null
}

function relaySince(rn) {
  const ms = relayActiveFrom(rn)
  return ms != null ? new Date(ms).toISOString() : ''
}

function relayTo(rn) {
  const ms = relayActiveTo(rn)
  return ms != null ? new Date(ms).toISOString() : ''
}

function ensureRelayBase(rn) {
  if (relayBaseFromMs.value[rn] != null) return
  const w = presetWindowMs(relayRangeVal.value[rn] || '24h')
  relayBaseFromMs.value[rn] = w.from
  relayBaseToMs.value[rn] = w.to
}

async function loadRelayStats(r) {
  const rn = r.relayNumber
  const request = Symbol()
  relayStatsRequests.set(rn, request)
  await ensureDowntimes()
  if (relayStatsRequests.get(rn) !== request) return
  ensureRelayBase(rn)
  const since = relaySince(rn)
  const to = relayTo(rn)
  let rows = []
  try {
    rows = await getRelayTelemetry(Number(chipId), rn, since || undefined, to || undefined)
  } catch { return }
  if (relayStatsRequests.get(rn) !== request) return
  rows.sort((a, b) => new Date(a.time) - new Date(b.time))
  const switches = []
  let prev = null
  for (const row of rows) {
    const s = row.state === 1 ? 1 : 0
    if (prev === s) continue
    switches.push({ time: row.time, state: s })
    prev = s
  }
  const startMs = relayActiveFrom(rn) ?? (switches.length ? new Date(switches[0].time).getTime() : null)
  const endMs = relayActiveTo(rn) ?? (switches.length ? new Date(switches[switches.length - 1].time).getTime() : null)
  const last = switches.at(-1)
  if (last && endMs > Date.parse(last.time)) {
    switches.push({ time: new Date(endMs).toISOString(), state: last.state })
  }
  relayStatsData.value[rn] = {
    labels: switches.map(x => x.time),
    states: switches.map(x => x.state),
    startMs,
    endMs,
  }
}

function refreshOpenRelayStats(changedRelayNumber, eventTime) {
  const relay = activeRelay.value
  if (!relay) return
  const rn = relay.relayNumber
  if (!relayStatsOpen.value[rn]) return
  const selected = relaySelection.value[rn]
  const livePreset = relayFollowsNow[rn]
  const followsNow = livePreset && !selected
  const end = Math.max(Date.now(), relayBaseToMs.value[rn] ?? 0, Number(eventTime) || 0)
  if (followsNow) {
    relayBaseFromMs.value[rn] = end - rangeDurationMs(relayRangeVal.value[rn] || '24h')
    relayBaseToMs.value[rn] = end
  } else if (livePreset && selected && Number(eventTime) > selected.to) {
    relayBaseFromMs.value[rn] = end - rangeDurationMs(relayRangeVal.value[rn] || '24h')
    relayBaseToMs.value[rn] = end
    relaySelection.value[rn] = { from: end - (selected.to - selected.from), to: end }
  }
  if (followsNow || changedRelayNumber === Number(rn)) return loadRelayStats(relay)
}

async function toggleRelayStats(r) {
  const rn = r.relayNumber
  relayStatsOpen.value[rn] = !relayStatsOpen.value[rn]
  if (relayStatsOpen.value[rn]) {
    if (!relayRangeVal.value[rn]) relayRangeVal.value[rn] = '24h'
    if (relayBaseFromMs.value[rn] == null) {
      relayFollowsNow[rn] = true
      const w = presetWindowMs(relayRangeVal.value[rn])
      relayBaseFromMs.value[rn] = w.from
      relayBaseToMs.value[rn] = w.to
    }
    relaySelection.value[rn] = null
    await loadRelayStats(r)
  }
}

async function selectRelayRange(r, v) {
  const rn = r.relayNumber
  relayFollowsNow[rn] = true
  relayRangeVal.value[rn] = v
  relaySelection.value[rn] = null
  const w = presetWindowMs(v)
  relayBaseFromMs.value[rn] = w.from
  relayBaseToMs.value[rn] = w.to
  await loadRelayStats(r)
}

async function applyRelayCustom(r) {
  const rn = r.relayNumber
  const fromMs = zoneInputToMs(relayCustomFrom.value[rn], device.value?.tzOffsetMinutes)
  const toMs = zoneInputToMs(relayCustomTo.value[rn], device.value?.tzOffsetMinutes)
  if (fromMs == null || toMs == null || toMs <= fromMs) return
  relayFollowsNow[rn] = false
  relayRangeVal.value[rn] = 'custom'
  relaySelection.value[rn] = null
  relayBaseFromMs.value[rn] = fromMs
  relayBaseToMs.value[rn] = toMs
  await loadRelayStats(r)
}

function applyRelayRange(r, { from, to }) {
  const rn = r.relayNumber
  const fromMs = Math.floor(from / 60000) * 60000
  const toMs = Math.ceil(to / 60000) * 60000
  const baseFrom = relayActiveFrom(rn)
  const baseTo = relayActiveTo(rn)
  if (baseFrom == null || baseTo == null || !(toMs > fromMs)) return
  const f = Math.max(baseFrom, fromMs)
  const t = Math.min(baseTo, toMs)
  if (!(t > f)) return
  relaySelection.value[rn] = { from: f, to: t }
  loadRelayStats(r)
}

function applyRelayTimelineRange(r, { from, to }) {
  const rn = r.relayNumber
  const fromMs = Math.floor(from / 60000) * 60000
  const toMs = Math.ceil(to / 60000) * 60000
  const baseFrom = relayBaseFromMs.value[rn]
  const baseTo = relayBaseToMs.value[rn]
  if (baseFrom == null || baseTo == null || !(toMs > fromMs)) return
  const f = Math.max(baseFrom, fromMs)
  const t = Math.min(baseTo, toMs)
  if (!(t > f)) return
  relaySelection.value[rn] = { from: f, to: t }
  loadRelayStats(r)
}

async function shiftRelayRange(r, direction) {
  const rn = r.relayNumber
  const from = relayBaseFromMs.value[rn]
  const to = relayBaseToMs.value[rn]
  if (from == null || to == null) return
  const width = to - from
  const now = Date.now()
  let nextFrom = from + direction * width
  let nextTo = to + direction * width
  if (direction > 0 && nextTo > now) {
    nextTo = now
    nextFrom = nextTo - width
  }
  if (nextFrom === from && nextTo === to) return
  relayFollowsNow[rn] = relayRangeVal.value[rn] !== 'custom' && nextTo === now
  relayBaseFromMs.value[rn] = nextFrom
  relayBaseToMs.value[rn] = nextTo
  relaySelection.value[rn] = null
  if (relayRangeVal.value[rn] === 'custom') {
    const offset = device.value?.tzOffsetMinutes
    relayCustomFrom.value[rn] = msToZoneInput(nextFrom, offset)
    relayCustomTo.value[rn] = msToZoneInput(nextTo, offset)
  }
  await loadRelayStats(r)
}

async function ensureDowntimes() {
  if (downtimes.value.length) return
  const last = lastUptimeFetch
  if (last && Date.now() - last < 60000) return
  lastUptimeFetch = Date.now()
  try {
    downtimes.value = computeDowntimes(await getServerUptimeHistory())
  } catch { /* ignore */ }
}

let lastUptimeFetch = 0

const isOnline = computed(() => statusesMap.value[chipId]?.status === 'online')
const isAdmin = computed(() => auth.user?.role === 'ADMIN')





// Оплата блока: срок общий для всех, кто имеет доступ, поэтому гейт смотрит на блок.
const payment = ref(null)
const isBlock = computed(() => device.value?.deviceType === 'BLOCK')
const firmwareVersions = computed(() => isBlock.value ? formatFirmwareVersions(device.value) : '')
const activeSensor = computed(() => sensors.value.find(s => Number(s.sensorNumber) === activeSensorNumber.value) || null)
const displayedSensors = computed(() => isBlock.value ? (activeSensor.value ? [activeSensor.value] : []) : sensors.value)
const blockClosed = computed(() => isBlock.value && !!payment.value && !payment.value.paid)
const payClass = computed(() => {
  if (!payment.value || payment.value.chargeable === false) return 'free'
  return payment.value.paid ? 'ok' : 'no'
})

// План блока админ задаёт здесь же: срок по умолчанию живёт в настройках, а конкретный
// блок — отдельно, без похода в базу.
const planDays = ref('')
const planUnlimited = ref(false)
const extendDays = ref('')
const planBusy = ref(false)
const planError = ref('')

async function loadPayment() {
  try {
    rememberPayment(await getDevicePayment(Number(chipId)))
  } catch {
    payment.value = null
  }
}

async function savePlan() {
  planBusy.value = true
  planError.value = ''
  try {
    const days = Number(planDays.value)
    const body = planUnlimited.value
      ? { unlimited: true }
      : (Number.isFinite(days) && days > 0 ? { days } : { unlimited: false })
    rememberPayment(await setDevicePayment(Number(chipId), body))
    pushNotification('План оплаты блока обновлён')
  } catch (e) {
    planError.value = e.response?.data?.message || 'Не удалось сохранить план'
  } finally {
    planBusy.value = false
  }
}

async function doExtend() {
  planBusy.value = true
  planError.value = ''
  try {
    rememberPayment(await extendDevicePayment(Number(chipId), Number(extendDays.value)))
    extendDays.value = ''
    pushNotification('Срок продлён')
  } catch (e) {
    planError.value = e.response?.data?.message || 'Не удалось продлить'
  } finally {
    planBusy.value = false
  }
}

async function doReset() {
  if (!window.confirm('Снять все доступы к блоку и отозвать все живые ссылки? '
    + 'Отсчёт оплаты обнулится и снова пойдёт с первого подтверждения ID и ключа.')) return
  planBusy.value = true
  planError.value = ''
  try {
    await resetDeviceRegistrations(Number(chipId))
    pushNotification('Все регистрации блока отменены')
    await loadAccess()
    await load()
  } catch (e) {
    planError.value = e.response?.data?.message || 'Не удалось отменить регистрации'
  } finally {
    planBusy.value = false
  }
}
// Права живут на устройстве: один и тот же человек на своём блоке — хозяин,
// на чужом — наблюдатель. Роль аккаунта (ADMIN/USER) тут ни при чём.
const myAccessRole = computed(() => accessList.value.find(a => a.userId === auth.user?.id)?.accessRole)
// An admin controls and manages access only while the device has no owner (or owns it).
const othersDevice = computed(() => !!device.value?.ownerUsername
  && device.value.ownerUsername !== auth.user?.username)
// The owner may grant admins full access to all their devices (main menu).
const adminTrusted = computed(() => isAdmin.value && othersDevice.value && !!device.value.ownerAdminAccess)
const adminLocked = computed(() => isAdmin.value && othersDevice.value && !device.value.ownerAdminAccess)
const ownerGrantedAdmins = computed(() => !isAdmin.value && !!auth.user?.adminAccess
  && device.value?.ownerUsername === auth.user?.username)
const canControl = computed(() => (isAdmin.value && !adminLocked.value)
  || (canControlRole(myAccessRole.value) && isDevicePaid(chipId)))
// The name is stored in the current user's display preferences.
const canEditDisplayName = computed(() => canControl.value || (isAdmin.value &&
  (isBlock.value || device.value?.deviceType === 'INDIVIDUAL_SENSOR')))
// Поделиться устройством может только владелец (OWNER); оплата для
// этого не нужна — приглашение открывает доступ, а не возможность управлять. Админу
// приглашение не показываем: у него другие механизмы (ключ комплектного листа, доступ).
const canShare = computed(() => !isAdmin.value && isOwnerRole(myAccessRole.value))
const canInvite = computed(() => canShare.value && device.value?.deviceType !== 'INDIVIDUAL_SENSOR' && !blockClosed.value)
// Changing or revoking other accounts' access: the owner or an admin (server enforces it too).
const canManageAccess = computed(() => (isAdmin.value && !adminLocked.value) || isOwnerRole(myAccessRole.value))

function accessRoleLabel(role) {
  if (role === 'OWNER') return 'владелец'
  return role === 'VIEWER' ? 'только чтение' : 'управление'
}

const invites = ref([])
const inviteAccessRole = ref('USER')
const accessList = ref([])
const sharingDialog = ref(null)
const deviceKey = ref(null)
const keyBusy = ref(false)

async function loadAccess() {
  try {
    accessList.value = await listDeviceAccess(chipId)
    // Кэш нужен роутеру: настройки блока открываются отдельным маршрутом.
    rememberDeviceAccess(chipId, accessList.value.find(a => a.userId === auth.user?.id)?.accessRole)
  } catch {
    accessList.value = []
  }
}

async function toggleKey() {
  if (deviceKey.value) {
    deviceKey.value = null
    return
  }
  await loadKey()
}

async function loadKey() {
  keyBusy.value = true
  try {
    deviceKey.value = (await getDeviceKey(chipId)).key
  } catch (e) {
    inviteError.value = e.response?.data?.message || 'Не удалось получить ключ'
  } finally {
    keyBusy.value = false
  }
}

async function copyKey() {
  try {
    await navigator.clipboard.writeText(`ID ${device.value.chipId} · ключ ${deviceKey.value}`)
    pushNotification('Ключ скопирован')
  } catch {
    inviteError.value = 'Скопируйте вручную'
  }
}

async function regenKey() {
  if (!confirm('Перевыпустить ключ? Прежний комплектный лист перестанет подходить.')) return
  keyBusy.value = true
  try {
    deviceKey.value = (await regenerateDeviceKey(chipId)).key
    pushNotification('Ключ перевыпущен')
  } finally {
    keyBusy.value = false
  }
}

async function swapAccessRole(a) {
  const next = a.accessRole === 'VIEWER' ? 'USER' : 'VIEWER'
  await grantDeviceAccess(chipId, a.userId, next)
  await loadAccess()
}

async function revokeAccess(a) {
  if (!confirm(`Отозвать доступ у ${a.username}?`)) return
  await revokeDeviceAccess(chipId, a.userId)
  await loadAccess()
}
const lastInvite = ref(null)
const inviteBusy = ref(false)
const inviteError = ref('')

function fmtDate(value) {
  if (!value) return '—'
  const d = new Date(value)
  return `${String(d.getDate()).padStart(2, '0')}.${String(d.getMonth() + 1).padStart(2, '0')}`
}

function fmtSend(seconds) {
  if (seconds == null) return null
  if (seconds >= 3600) {
    const h = Math.floor(seconds / 3600)
    const m = Math.round((seconds % 3600) / 60)
    return m ? `${h} ч ${m} мин` : `${h} ч`
  }
  if (seconds >= 60) return `${Math.round(seconds / 60)} мин`
  return `${seconds} с`
}

function sensorConfigText(s) {
  const parts = []
  if (s.sleep != null) parts.push(`Изм. ${fmtMeasurementInterval(s.sleep)}`)
  if (s.send != null) parts.push(`отпр. ${fmtSend(s.send)}`)
  if (s.percentN != null || s.percentS != null) parts.push(`пределы ${s.percentN ?? 0}/${s.percentS ?? 0} %`)
  if (s.minVoltage != null) parts.push(`мин. напр. ${Math.round(s.minVoltage) / 1000} В`)
  if (isBlock.value) {
    const warningVoltage = s.warningVoltage != null ? s.warningVoltage / 1000 : batteryWarningV(s.batteryType)
    parts.push(`батарейка ${batteryLabel(s.batteryType)}`)
    parts.push(`порог уведомления ${warningVoltage} В`)
  }
  return parts.join(' · ')
}

function inviteUrl(token) {
  return `${location.origin}/invite/${token}`
}

async function loadInvites() {
  // Админ раздаёт доступ напрямую, а приглашения ему сервер не отдаёт (403) — запроса нет.
  if (isAdmin.value) return
  if (!canShare.value) return
  try {
    invites.value = await listInvites(chipId)
  } catch {
    invites.value = []
  }
}

async function makeInvite() {
  inviteBusy.value = true
  inviteError.value = ''
  try {
    lastInvite.value = await createInvite(chipId, inviteAccessRole.value)
    await loadInvites()
  } catch (e) {
    inviteError.value = e.response?.data?.message || 'Не удалось создать ссылку'
  } finally {
    inviteBusy.value = false
  }
}

async function copyInvite(token) {
  const url = inviteUrl(token)
  try {
    await navigator.clipboard.writeText(url)
    pushNotification('Ссылка скопирована')
  } catch {
    inviteError.value = 'Скопируйте ссылку вручную'
  }
}

/**
 * Отозванные и истёкшие ссылки: они больше никому ничего не дают и только мешают в
 * списке. Принятые сюда не попадают — они объясняют, кому выдавался доступ.
 */
const removableInvites = computed(() => invites.value.filter(i => !i.acceptedAt))
const clearBusy = ref(false)
const inviteDeleteBusy = ref(null)

async function clearFinished() {
  if (!confirm('Убрать из списка отозванные и истёкшие ссылки? Принятые останутся.')) return
  clearBusy.value = true
  try {
    const res = await clearFinishedInvites(chipId)
    if (lastInvite.value && removableInvites.value.some(i => i.id === lastInvite.value.id)) {
      lastInvite.value = null
    }
    await loadInvites()
    pushNotification(`Убрано ссылок: ${res.removed}`)
  } catch (e) {
    pushNotification(e.response?.data?.message || 'Не удалось очистить список')
  } finally {
    clearBusy.value = false
  }
}

/**
 * Полная очистка: в отличие от очистки завершённых перестают работать и живые ссылки,
 * которые уже разосланы. Поэтому спрашиваем отдельно и прямо говорим, что именно
 * пропадёт.
 */
async function clearEverything() {
  const accepted = invites.value.filter(i => i.acceptedAt).length
  const live = invites.value.length - accepted
  const warning =
    `Удалить все ${invites.value.length} ссылок на это устройство?\n\n`
    + `Принятые: ${accepted}. Доступ у этих людей останется.\n`
    + `Ещё живые: ${live}.${live ? ' Они перестанут работать — если их уже разослали, их придётся выдать заново.' : ''}`
  if (!confirm(warning)) return
  clearBusy.value = true
  try {
    const res = await clearAllInvites(chipId)
    lastInvite.value = null
    await loadInvites()
    pushNotification(`Удалено ссылок: ${res.removed}`)
  } catch (e) {
    pushNotification(e.response?.data?.message || 'Не удалось удалить ссылки')
  } finally {
    clearBusy.value = false
  }
}

async function dropInvite(invite) {
  await revokeInvite(chipId, invite.id)
  if (lastInvite.value?.id === invite.id) lastInvite.value = null
  await loadInvites()
}

async function deleteAcceptedInvite(invite) {
  if (!invite.acceptedAt || inviteDeleteBusy.value != null) return
  if (!confirm(`Удалить запись о принятом приглашении${invite.acceptedBy ? ` пользователя ${invite.acceptedBy}` : ''}? Доступ к устройству останется.`)) return
  inviteDeleteBusy.value = invite.id
  try {
    await deleteInvite(chipId, invite.id)
    if (lastInvite.value?.id === invite.id) lastInvite.value = null
    await loadInvites()
  } catch (e) {
    pushNotification(e.response?.data?.message || 'Не удалось удалить приглашение', 'error')
  } finally {
    inviteDeleteBusy.value = null
  }
}

const displayName = computed(() => {
  if (device.value?.deviceType === 'BLOCK') {
    return getBlockName(chipId) || device.value?.name || 'Блок'
  }
  return getIndividualName(chipId) || device.value?.name || 'Датчик'
})

const editableName = computed(() => {
  const pref = device.value?.deviceType === 'BLOCK' ? getBlockName(chipId) : getIndividualName(chipId)
  return pref || device.value?.name || ''
})

watch(() => alarmState.version, refreshThresholdAlarms)

onMounted(async () => {
  await loadPage()
})

async function loadPage() {
  pageError.value = ''
  try {
    await load()
    await loadAccess()
    await loadInvites()
    pageReady.value = true
    restoreDevicePosition()
  } catch {
    pageError.value = 'Не удалось загрузить устройство'
  }
}

let wsUnsub = null
let refreshTimer = null
let liveTimer = null
let liveBusy = false
/** Текущее время для подписей «сколько назад» рядом с «Получено». */
const nowTick = ref(Date.now())
let agoTimer = null

function isThisDevice(value) {
  return value !== undefined && value !== null && String(value) === String(chipId)
}

/**
 * Точечное обновление без полного load(): WS может умереть при уходе телефона
 * в фон, а спящий датчик reconnect не инициирует. Опрос страховит live-обновления.
 */
async function refreshLive() {
  if (!pageReady.value || liveBusy || blockClosed.value) return
  if (typeof document !== 'undefined' && document.visibilityState === 'hidden') return
  liveBusy = true
  try {
    const before = sensors.value.map(s => String(s.sensorChipId ?? s.chipId)).sort().join(',')
    const [list, relayList, statuses] = await Promise.all([
      getDeviceSensors(Number(chipId)),
      getDeviceRelays(Number(chipId)),
      getDeviceStatuses(),
    ])
    const after = list.map(s => String(s.sensorChipId ?? s.chipId)).sort().join(',')
    sensors.value = list
    relays.value = relayList
    const map = {}
    for (const s of statuses) map[s.chipId] = s
    statusesMap.value = map
    if (isBlock.value) {
      const bt = await getBlockTelemetry(Number(chipId))
      blockTelemetry.value = bt[0] || null
    }
    nowTick.value = Date.now()
    // Появился или пропал датчик — догружаем калибровки и шкалы полным load().
    if (before !== after) await load()
    await refreshOpenRelayStats()
  } catch { /* оплата/закрытый блок/сеть — молча ждём следующий тик */ } finally {
    liveBusy = false
  }
}

function onVisibilityChange() {
  if (document.visibilityState !== 'visible') return
  connectWs()
  refreshLive()
}

function onOnline() {
  connectWs()
  refreshLive()
}

onMounted(() => {
  agoTimer = setInterval(() => { nowTick.value = Date.now() }, 30000)
  liveTimer = setInterval(refreshLive, 15000)
  document.addEventListener('visibilitychange', onVisibilityChange)
  window.addEventListener('online', onOnline)
  wsUnsub = onWsMessage((msg) => {
    if ((msg.deviceId != null || msg.chipId != null) && !isThisDevice(msg.deviceId) && !isThisDevice(msg.chipId)) return
    // Служебный статус MQTT-подключения (без deviceId) — не состояние этого устройства.
    if (msg.type === 'status' && msg.deviceId == null && msg.chipId == null) return
    if (msg.type === 'status' && typeof msg.status !== 'undefined') {
      statusesMap.value = {
        ...statusesMap.value,
        [chipId]: { chipId, status: msg.status, lastSeen: msg.timestamp ?? statusesMap.value[chipId]?.lastSeen }
      }
    }
    // STATE_R reports the live state. Legacy EVENT_R can also report a switch.
    if ((msg.type === 'relayState' || msg.type === 'relayEvent') && msg.relay != null
        && (msg.state === 0 || msg.state === 1)) {
      const relay = relays.value.find(r => Number(r.relayNumber) === Number(msg.relay))
      if (relay) relay.state = msg.state
      const key = String(msg.relay)
      if (pendingRelays.value[key]?.requestedState === msg.state) delete pendingRelays.value[key]
    }
    if ((msg.type === 'relayEvent' || msg.type === 'relayHistory')
        && activeRelay.value && Number(msg.relay) === Number(activeRelay.value.relayNumber)) {
      refreshOpenRelayStats(Number(msg.relay), msg.timestamp)
    }
    const liveTypes = ['status', 'sensor', 'sensors', 'relayState']
    if (!liveTypes.includes(msg.type)) return
    if (refreshTimer) return
    refreshTimer = setTimeout(async () => {
      refreshTimer = null
      try { await load() } catch { /* ignore */ }
    }, 1500)
  })
  connectWs()
})

onBeforeUnmount(() => {
  if (refreshTimer) { clearTimeout(refreshTimer); refreshTimer = null }
  if (liveTimer) { clearInterval(liveTimer); liveTimer = null }
  if (agoTimer) { clearInterval(agoTimer); agoTimer = null }
  document.removeEventListener('visibilitychange', onVisibilityChange)
  window.removeEventListener('online', onOnline)
  if (wsUnsub) wsUnsub()
})

async function load() {
  // Оплата спрашивается всегда: 402 на остальные запросы — это ожидаемое состояние
  // закрытого блока, а не ошибка страницы.
  await loadPayment()
  if (isBlock.value && payment.value && !payment.value.paid) {
    if (!device.value) {
      device.value = { chipId: Number(chipId), deviceType: 'BLOCK' }
    }
    return
  }
  device.value = await getDevice(Number(chipId))
  rememberDeviceOwner(device.value)
  const [relayList, sensorList, statuses, registered, telemetry] = await Promise.all([
    getDeviceRelays(Number(chipId)),
    getDeviceSensors(Number(chipId)),
    getDeviceStatuses(),
    isBlock.value ? getDeviceRegisteredSensors(Number(chipId)) : [],
    isBlock.value ? getBlockTelemetry(Number(chipId)) : [],
    loadLastEvents(),
  ])
  relays.value = relayList
  sensors.value = sensorList
  await refreshThresholdAlarms()
  // Калибровки влажности: нужны для показа % и предупреждения о погружении.
  await Promise.all(sensors.value
    .filter(s => (s.sensorType ?? 0) === 0 && s.moistureAdc != null)
    .map(s => loadCalibration(Number(s.sensorChipId ?? s.chipId))))
  // Шкалы-градиенты: для цветной индикации влажности рядом с показаниями.
  await Promise.all(sensors.value
    .filter(s => (s.sensorType ?? 0) === 0 && s.sensorChipId)
    .map(async s => {
      const chip = Number(s.sensorChipId)
      try {
        const sc = await getMoistureScale(chip)
        moistureScales.value = { ...moistureScales.value, [chip]: sc }
      } catch { /* без шкалы — просто без цвета */ }
    }))
  // Шкалы-градиенты v1/v2/v3 — цветные индикации температуры/влажности/света.
  await Promise.all(sensors.value
    .filter(s => s.sensorChipId)
    .map(async s => {
      const chip = Number(s.sensorChipId)
      try {
        const list = await getSensorScales(chip)
        const map = {}
        for (const sc of list || []) {
          if (sc.enabled && sc.minValue != null && sc.maxValue != null) map[sc.fieldKey] = sc
        }
        fieldScales.value = { ...fieldScales.value, [chip]: map }
      } catch { /* без шкал — просто без цвета */ }
    }))
  if (device.value?.deviceType === 'BLOCK') {
    registeredSensors.value = registered
    if (!registeredSensors.value.some(sensor => Number(sensor.slot) === activeSensorNumber.value) && registeredSensors.value.length) {
      activeSensorNumber.value = Number(registeredSensors.value[0].slot)
    }
    blockTelemetry.value = telemetry[0] || null
  }
  const map = {}
  for (const s of statuses) map[s.chipId] = s
  statusesMap.value = map
}

function sensorChannels(sensor) {
  const sensorId = String(sensor.sensorChipId ?? sensor.chipId ?? '')
  return relays.value
    .filter(relay => relay.sensorId && String(relay.sensorId) === sensorId)
    .map(relay => Number(relay.relayNumber))
    .sort((a, b) => a - b)
    .map(number => `R${number}`)
}

function openSensor(s) {
  const chip = s.sensorChipId ?? s.chipId
  if (!chip) return
  saveDevicePosition(s)
  router.push(`/sensor/${chip}?deviceId=${chipId}`)
}

function saveDevicePosition({ sensorNumber, relayNumber } = {}) {
  try {
    sessionStorage.setItem(`device-detail-return-${chipId}`, JSON.stringify({
      scrollY: window.scrollY,
      sensorNumber: Number(sensorNumber) || activeSensorNumber.value,
      relayNumber: Number(relayNumber) || activeRelayNumber.value,
      savedAt: Date.now(),
    }))
  } catch { /* session storage may be unavailable */ }
}

function restoreDevicePosition() {
  const key = `device-detail-return-${chipId}`
  try {
    const saved = JSON.parse(sessionStorage.getItem(key) || 'null')
    sessionStorage.removeItem(key)
    if (!saved || Date.now() - saved.savedAt > 10 * 60 * 1000) return
    if (Number.isInteger(saved.sensorNumber) && saved.sensorNumber >= 1 && saved.sensorNumber <= 8) {
      activeSensorNumber.value = saved.sensorNumber
    }
    if (Number.isInteger(saved.relayNumber) && saved.relayNumber >= 1 && saved.relayNumber <= 8) {
      activeRelayNumber.value = saved.relayNumber
    }
    requestAnimationFrame(() => window.scrollTo(0, Math.max(0, Number(saved.scrollY) || 0)))
  } catch { /* ignore invalid saved position */ }
}

function openSensorSettings(s) {
  if (!canControl.value) return
  if (!isOnline.value) {
    pushNotification('Блок оффлайн — настройка датчика недоступна', 'warn')
    return
  }
  if (!s.sensorNumber) {
    pushNotification('У датчика нет слота — настройка через блок невозможна', 'warn')
    return
  }
  saveDevicePosition(s)
  router.push(`/device/${chipId}/sensor/${s.sensorNumber}`)
}

function openIndividualSensorSettings(s) {
  if (!canControl.value) return
  const chip = s.sensorChipId ?? s.chipId ?? chipId
  if (!chip) return
  router.push(`/sensor/${chip}/settings`)
}

async function toggle(r, state) {
  if (!canControl.value || !isOnline.value) return
  pendingRelays.value[String(r.relayNumber)] = { state: r.state ? 1 : 0, requestedState: Number(state) }
  busy.value = r.id
  try {
    await api.post(`/relays/${r.id}/command`, { state })
  } catch (e) {
    delete pendingRelays.value[String(r.relayNumber)]
    pushNotification(e?.response?.data?.message || 'Не удалось переключить канал', 'error')
  } finally {
    busy.value = null
  }
}

function saveName(name) {
  if (!canEditDisplayName.value) return
  if (device.value?.deviceType === 'BLOCK') setBlockName(chipId, name)
  else setIndividualName(chipId, name)
}

function getLabel(sensor, field) {
  return getFieldName(sensor.sensorType, field)
}

function getUnit(sensor, field) {
  return getFieldUnit(sensor.sensorType, field)
}

async function refreshThresholdAlarms() {
  try {
    const fields = ['v0', 'v1', 'v2', 'v3']
    const alarms = await Promise.all(fields.map(field => listAlarms(`THRESHOLD_${field.toUpperCase()}`, 200)))
    const active = new Map()
    fields.forEach((field, index) => {
      for (const alarm of alarms[index]) {
        if (alarm.endedAt || !isThisDevice(alarm.deviceId)) continue
        const chip = String(alarm.chipId)
        if (!active.has(chip)) active.set(chip, new Set())
        active.get(chip).add(field)
      }
    })
    activeThresholdAlarms.value = active
  } catch {
    activeThresholdAlarms.value = new Map()
  }
}

function hasThresholdAlarm(sensor, field) {
  const chip = String(sensor.sensorChipId ?? sensor.chipId)
  return activeThresholdAlarms.value.get(chip)?.has(field) ?? false
}

function sensorTabHasAlarm(number) {
  const sensor = sensors.value.find(s => Number(s.sensorNumber) === number)
  return sensor ? ['v0', 'v1', 'v2', 'v3'].some(field => hasThresholdAlarm(sensor, field)) : false
}

const showVacc = computed(() => !isVaccHidden(chipId))

function onVaccChange(visible) {
  setVaccVisible(chipId, visible)
}

function showField(sensor, field) {
  // Скрытие — свойство датчика, а не его типа: аппаратные каналы у разных датчиков разные
  if (isFieldHidden(sensor.sensorChipId ?? chipId, field)) return false
  if (field === 'v0') return sensor.moistureAdc != null
  if (field === 'v1') return sensor.temperature != null
  if (field === 'v2') return sensor.humidity != null
  if (field === 'v3') return sensor.light != null
  return true
}

function hasAnyData(s) {
  return s.moistureAdc != null || s.temperature != null || s.humidity != null || s.light != null || s.battery != null
}

/** Калибровка влажности этого датчика (null — не тип 0 или не загружена). */
function moistureCal(s) {
  if ((s.sensorType ?? 0) !== 0) return null
  return calibrationFor(Number(s.sensorChipId ?? s.chipId))
}

function moisturePct(s) {
  const cal = moistureCal(s)
  return cal ? adcToPercent(s.moistureAdc, cal) : null
}

/** Цвет влажности по сохранённой шкале-градиенту датчика (null — если её нет). */
function moistureColor(s) {
  const chip = Number(s.sensorChipId ?? s.chipId)
  return moistureScaleColor(moistureScales.value[chip], moisturePct(s))
}

/** Цвет поля v1/v2/v3 по сохранённой шкале-градиенту (null — если её нет). */
function fieldColor(s, key, value) {
  const chip = Number(s.sensorChipId ?? s.chipId)
  return sensorScaleColor(fieldScales.value[chip]?.[key], value)
}

function moistureImmersion(s) {
  const cal = moistureCal(s)
  return cal ? immersionWarning(s.moistureAdc, cal) : false
}

const BREAK_THRESHOLD_MS = 60000

function classifyIntervals(log) {
  const intervals = []
  let start = null
  for (const e of log) {
    const t = new Date(e.time).getTime()
    if (e.status === 'offline') {
      if (start === null) start = t
    } else if (start !== null) {
      const durationMs = t - start
      intervals.push({ start, end: t, durationMs, type: durationMs > BREAK_THRESHOLD_MS ? 'outage' : 'micro' })
      start = null
    }
  }
  if (start !== null) intervals.push({ start, end: null, durationMs: null, type: 'ongoing' })
  return intervals
}

const statusSummary = computed(() => {
  const outages = statusIntervals.value.filter(i => i.type === 'outage')
  return {
    outages: outages.length,
    micro: statusIntervals.value.filter(i => i.type === 'micro').length,
    longest: outages.reduce((m, i) => Math.max(m, i.durationMs), 0),
    ongoing: statusIntervals.value.some(i => i.type === 'ongoing'),
  }
})

function formatDuration(ms) {
  const s = Math.round(ms / 1000)
  if (s >= 86400) return `${Math.floor(s / 86400)} д ${Math.floor((s % 86400) / 3600)} ч`
  if (s >= 3600) return `${Math.floor(s / 3600)} ч ${Math.floor((s % 3600) / 60)} мин`
  if (s >= 60) return `${Math.floor(s / 60)} мин`
  return `${s} c`
}

async function loadStats() {
  await ensureDowntimes()
  ensureBlockBase()
  const since = activeFromMs.value != null ? new Date(activeFromMs.value).toISOString() : undefined
  const to = activeToMs.value != null ? new Date(activeToMs.value).toISOString() : undefined
  // Последнее статус-событие до начала окна: нужно, чтобы растянуть ряд влево
  // только при реально известном значении. Без него линия «выдумывала» онлайн
  // за период до запуска сервиса, когда данных ещё не было (как у RSSI/Vbat).
  const [block, statusLog, statusBefore] = await Promise.all([
    getBlockTelemetry(chipId, since, to),
    getDeviceStatusLog(chipId, since, to),
    since ? getDeviceStatusLog(chipId, undefined, since).catch(() => []) : Promise.resolve([]),
  ])
  blockStatsData.value = block.reverse()
  statusStatsData.value = statusLog.reverse()
  timeLabels.value = blockStatsData.value.map(d => d.time)
  statusTimeLabels.value = statusStatsData.value.map(d => d.time)

  // Общие границы времени для всех графиков статистики (единый масштаб).
  const toMs = arr => arr.map(t => new Date(t).getTime()).filter(n => !isNaN(n))
  const bt = toMs(timeLabels.value)
  const st = toMs(statusTimeLabels.value)
  const all = bt.concat(st)
  const dataMax = all.length ? Math.max(...all) : null
  const dataMin = all.length ? Math.min(...all) : null
  statsXMin.value = activeFromMs.value != null ? activeFromMs.value : dataMin
  statsXMax.value = activeToMs.value != null ? activeToMs.value : dataMax

  // Растягиваем статусный ряд до границ окна: влево — только если статус на
  // левом крае известен (последнее событие до окна), иначе линия начинается
  // от первой записи — период неопределённости остаётся пустым, как на
  // графиках телеметрии. Вправо — по последнему известному значению.
  const rows = statusStatsData.value
  const xMin = statsXMin.value
  const xMax = statsXMax.value
  const knownBefore = statusBefore.length ? statusBefore[0] : null
  if (xMin != null) {
    const firstMs = rows.length ? new Date(rows[0].time).getTime() : null
    if (firstMs == null && knownBefore) {
      rows.push({ ...knownBefore, time: new Date(xMin).toISOString() })
    } else if (firstMs != null && firstMs > xMin && knownBefore) {
      rows.unshift({ ...knownBefore, time: new Date(xMin).toISOString() })
    }
  }
  if (xMax != null && rows.length && new Date(rows[rows.length - 1].time).getTime() < xMax) {
    rows.push({ ...rows[rows.length - 1], time: new Date(xMax).toISOString() })
  }
  statusTimeLabels.value = rows.map(d => d.time)
  statusIntervals.value = classifyIntervals(rows)
}

async function toggleStats() {
  showStats.value = !showStats.value
  if (showStats.value) await loadStats()
}

async function setRange(r) {
  range.value = r
  showStats.value = true
  selection.value = null
  const w = presetWindowMs(r)
  baseFromMs.value = w.from
  baseToMs.value = w.to
  await loadStats()
}

function applyCustom() {
  const sinceMs = zoneInputToMs(customFrom.value, device.value?.tzOffsetMinutes)
  const toMs = zoneInputToMs(customTo.value, device.value?.tzOffsetMinutes)
  if (sinceMs == null || toMs == null || toMs <= sinceMs) return
  range.value = 'custom'
  showStats.value = true
  selection.value = null
  baseFromMs.value = sinceMs
  baseToMs.value = toMs
  loadStats()
}

function applyBlockRange({ from, to }) {
  const fromMs = Math.floor(from / 60000) * 60000
  const toMs = Math.ceil(to / 60000) * 60000
  const baseFrom = activeFromMs.value
  const baseTo = activeToMs.value
  if (baseFrom == null || baseTo == null || !(toMs > fromMs)) return
  const f = Math.max(baseFrom, fromMs)
  const t = Math.min(baseTo, toMs)
  if (!(t > f)) return
  selection.value = { from: f, to: t }
  loadStats()
}

function applyBlockTimelineRange({ from, to }) {
  const fromMs = Math.floor(from / 60000) * 60000
  const toMs = Math.ceil(to / 60000) * 60000
  const baseFrom = baseFromMs.value
  const baseTo = baseToMs.value
  if (baseFrom == null || baseTo == null || !(toMs > fromMs)) return
  const f = Math.max(baseFrom, fromMs)
  const t = Math.min(baseTo, toMs)
  if (!(t > f)) return
  selection.value = { from: f, to: t }
  loadStats()
}

async function shiftBlockRange(direction) {
  const from = baseFromMs.value
  const to = baseToMs.value
  if (from == null || to == null) return
  const width = to - from
  let nextFrom = from + direction * width
  let nextTo = to + direction * width
  if (direction > 0 && nextTo > Date.now()) {
    nextTo = Date.now()
    nextFrom = nextTo - width
  }
  if (nextFrom === from && nextTo === to) return
  baseFromMs.value = nextFrom
  baseToMs.value = nextTo
  selection.value = null
  if (range.value === 'custom') {
    const offset = device.value?.tzOffsetMinutes
    customFrom.value = msToZoneInput(nextFrom, offset)
    customTo.value = msToZoneInput(nextTo, offset)
  }
  await loadStats()
}
</script>

<style scoped>
.device { max-width: 600px; margin: 0 auto; padding: 1rem; }
.pay-line { font-size: 0.85rem; margin-bottom: 0.5rem; color: var(--text-dim); }
.pay-line.ok { color: var(--success); }
.pay-line.no { color: var(--danger); }
.pay-line.free { color: var(--text-faint); }
.paywall-text { color: var(--text-muted); font-size: 0.9rem; line-height: 1.5; margin: 0.25rem 0 0; }
.pay-admin-row { display: flex; gap: 8px; align-items: center; flex-wrap: wrap; margin-bottom: 8px; }
.pay-admin-row input[type='number'] { width: 90px; }
.header-row { display: flex; align-items: center; gap: 0.75rem; position: sticky; top: 0; z-index: 50; margin: -1rem -1rem 1.5rem; padding: 1rem; background: var(--bg); }
.header-row h2 { color: var(--text-strong); flex: 1; }
.editable { cursor: pointer; border-bottom: 1px dashed var(--border); }
.editable:hover { color: var(--accent); }
.type-tag { font-size: 0.7rem; padding: 0.2rem 0.5rem; border-radius: 4px; background: var(--tag-bg-ok); color: var(--text); }
.status-tag { font-size: 0.7rem; padding: 0.2rem 0.5rem; border-radius: 4px; }
.status-tag.online { background: var(--tag-bg-ok); color: var(--success); }
.status-tag.offline { background: var(--bg-accent); color: var(--danger); }
.btn { padding: 0.4rem 0.8rem; border: 1px solid var(--btn-border); border-radius: 6px; cursor: pointer; font-size: 0.8rem; background: var(--btn-bg); color: var(--btn-text); }
.btn:hover:not(:disabled) { background: var(--btn-bg-hover); border-color: var(--btn-border); }
.btn.small { font-size: 0.75rem; padding: 0.3rem 0.6rem; }
.btn.secondary { background: var(--btn-bg-hover); }
.btn.danger { background: var(--bg-accent); border-color: var(--bg-accent); color: var(--on-accent); }
.btn.danger:hover:not(:disabled) { background: #7a2222; border-color: #7a2222; color: #fff; }
.btn.active { background: var(--bg-active); border-color: var(--accent); color: var(--on-accent); }
/* Раньше при 0.5 opacity кнопки «Вкл/Выкл» на карточке канала (var(--bg-card))
   и в hover-режиме карточки (var(--bg-primary)) визуально совпадали с фоном. */
.btn:disabled { cursor: default; background: var(--btn-disabled-bg); border-color: var(--btn-disabled-border); color: var(--btn-disabled-text); opacity: 0.7; }
.section-head { display: flex; align-items: center; justify-content: space-between; gap: 0.5rem; }
.section-head h3 { margin: 0; }
.invite-error { color: var(--danger); font-size: 0.8rem; margin: 0.4rem 0; }
.invite-box { background: var(--bg); border: 1px solid var(--border); border-radius: 8px; padding: 0.6rem; margin-top: 0.6rem; }
.invite-actions { display: flex; flex-wrap: wrap; gap: 0.6rem; margin-top: 0.2rem; }
.invite-link { color: var(--accent); font-family: monospace; font-size: 0.75rem; word-break: break-all; margin-bottom: 0.4rem; }
.invite-note { color: var(--text-dim); font-size: 0.75rem; line-height: 1.4; margin-bottom: 0.5rem; }
.invite-cleanup { display: flex; gap: 0.5rem; flex-wrap: wrap; margin-top: 0.5rem; }
.invite-list { margin-top: 0.6rem; display: flex; flex-direction: column; gap: 0.35rem; }
.invite-row { display: flex; align-items: center; gap: 0.5rem; background: var(--bg); border-radius: 6px; padding: 0.35rem 0.5rem; }
.invite-delete { display: inline-flex; flex: none; padding: 0.25rem; border: none; border-radius: 6px; background: transparent; color: var(--text-dim); cursor: pointer; }
.invite-delete:hover:not(:disabled) { color: var(--danger); background: var(--bg-soft); }
.invite-delete:focus-visible { outline: 2px solid var(--accent); }
.invite-delete:disabled { opacity: 0.5; cursor: default; }
.role-select { padding: 0.25rem 0.4rem; border-radius: 6px; border: 1px solid var(--border); background: var(--bg); color: var(--text); font-size: 0.75rem; }
.invite-role { color: var(--muted-fg); font-size: 0.7rem; }
.invite-token { color: var(--text-dim); font-size: 0.75rem; }
.access-card { padding: 0.25rem 0.8rem; }
.access-entry { display: flex; align-items: center; flex-wrap: wrap; gap: 0.5rem; padding: 0.45rem 0; }
.access-entry + .access-entry { border-top: 1px solid var(--border-soft); }
.access-who { flex: 1 1 auto; min-width: 0; color: var(--text); font-size: 0.85rem; overflow-wrap: anywhere; }
.access-self { color: var(--text-faint); font-size: 0.75rem; }
.access-actions { display: flex; flex: 1 0 100%; flex-wrap: wrap; gap: 0.4rem; }
.invite-state { font-size: 0.7rem; flex: 1; }
.invite-state.ok { color: var(--success); }
.invite-state.no { color: var(--text-dim); }
.section { margin-bottom: 2rem; }
.section h3 { color: var(--text-muted); font-size: 0.9rem; text-transform: uppercase; letter-spacing: 1px; margin-bottom: 0.75rem; }
.relay-list, .sensor-list { display: flex; flex-direction: column; gap: 0.6rem; }
.relay-tabs { display: grid; grid-template-columns: repeat(8, minmax(0, 1fr)); gap: 0.2rem; align-items: end; margin-bottom: 0; border-bottom: 1px solid var(--border); }
.relay-tab { min-width: 0; padding: 0.45rem 0.1rem; border: 1px solid var(--border); border-bottom: 0; border-radius: 8px 8px 0 0; background: var(--bg); font-size: 0.8rem; font-weight: 700; text-align: center; cursor: pointer; }
.relay-tab.on { color: var(--success); }
.relay-tab.off { color: var(--danger); }
.relay-tab.pending { color: var(--warn); }
.relay-tab.inactive { color: var(--text-muted); }
.relay-tab.active { position: relative; z-index: 2; padding-top: 0.7rem; border-color: var(--accent); background: var(--bg-card); }
.relay-tab.active::after { position: absolute; right: 0; bottom: -2px; left: 0; z-index: 2; height: 3px; background: var(--bg-card); content: ''; }
.sensor-tab.alarm { color: var(--danger); }
.relay-card { background: var(--bg-card); border-radius: 12px; padding: 0.9rem 1rem; box-shadow: var(--card-shadow); }
.relay-card.channel-card { border: 1px solid var(--accent); border-radius: 0 0 12px 12px; }
.relay-top { display: flex; align-items: center; gap: 0.6rem; margin-bottom: 0.6rem; }
.relay-name { flex: 1; min-width: 0; color: var(--text); font-size: 0.9rem; }
.state { font-size: 0.75rem; padding: 0.2rem 0.5rem; border-radius: 4px; }
.state.on { background: var(--tag-bg-ok); color: var(--success); }
.state.off { background: var(--bg-accent); color: var(--danger); }
.relay-actions { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); align-items: center; gap: 0.5rem; margin-top: 0.4rem; }
.relay-switch { position: relative; display: inline-flex; align-items: center; justify-content: center; width: 100%; min-width: 0; min-height: 2.35rem; box-sizing: border-box; padding: 0.35rem 2rem; border: 1px solid var(--border); border-radius: 999px; background: var(--relay-off-bg); color: var(--relay-off-text); cursor: pointer; }
.relay-switch.on { border-color: var(--success); background: var(--tag-bg-ok); }
.relay-switch:disabled { opacity: 0.55; cursor: default; }
.relay-switch:focus-visible, .relay-settings:focus-visible { outline: 2px solid var(--accent); outline-offset: 2px; }
.relay-switch-label { position: absolute; inset: 0; display: flex; align-items: center; justify-content: center; font-size: 0.75rem; font-weight: 700; pointer-events: none; }
.relay-switch-thumb { position: absolute; left: 0.25rem; width: 1.55rem; height: 1.55rem; border-radius: 50%; background: var(--danger); box-shadow: 0 1px 4px rgba(0,0,0,0.35); transition: left 0.18s ease, background 0.18s ease; }
.relay-switch.on .relay-switch-thumb { left: calc(100% - 1.8rem); background: var(--success); }
.relay-actions .relay-settings { width: 100%; min-width: 0; box-sizing: border-box; min-height: 2.35rem; border-radius: 999px; }
.relay-stats { margin-top: 0.6rem; }
.relay-stats > button { width: 100%; }
/* Раньше ghost был с прозрачным фоном и рамкой того же тона, что карточка — сливался. */
.btn.ghost { background: var(--btn-bg); border: 1px solid var(--btn-border); color: var(--btn-text); }
.btn.ghost:hover:not(:disabled) { background: var(--btn-bg-hover); border-color: var(--btn-border); color: var(--btn-text); }
.relay-stats-panel { margin-top: 0.6rem; padding: 0.6rem 0.8rem; background: var(--bg); border-radius: 10px; }
.dot { width: 0.7rem; height: 0.7rem; border-radius: 50%; flex-shrink: 0; }
.dot.on { background: var(--success); box-shadow: 0 0 6px rgba(46,204,113,0.5); }
  .dot.off { background: var(--danger); box-shadow: 0 0 6px rgba(231,76,60,0.5); }
  .dot.inactive { background: var(--text-muted); box-shadow: none; }
  .dot.pending { background: none; box-shadow: none; border-radius: 0; display: inline-flex; align-items: center; justify-content: center; font-size: 0.95rem; font-weight: 700; line-height: 1; }
  .dot.pending-on { color: var(--success); }
  .dot.pending-off { color: var(--danger); }
.relay-type { display: flex; flex-direction: column; align-items: flex-start; gap: 0.1rem; color: var(--text-muted); font-size: 0.72rem; white-space: normal; }
.relay-type strong { color: var(--text); font-weight: 700; }
.relay-type-comment { display: block; font-weight: 400; color: var(--text-muted); white-space: normal; }
.relay-type.unk { background: var(--banner-bg); border-color: var(--banner-border); color: var(--warn); }
.relay-last-time { margin-top: 0.4rem; text-align: right; font-size: 0.72rem; color: var(--text-dim); }
.sensor-card { background: var(--bg-card); border-radius: 12px; padding: 0.9rem 1rem; box-shadow: var(--card-shadow); }
.sensor-top { display: flex; align-items: center; gap: 0.5rem; margin-bottom: 0.5rem; }
.sensor-card-actions { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 0.5rem; margin: 0.4rem 0 0.6rem; }
.sensor-card-actions .relay-settings { width: 100%; min-width: 0; box-sizing: border-box; min-height: 2.35rem; border-radius: 999px; }
.sensor-title { display: flex; flex-direction: column; flex: 1; min-width: 0; gap: 0.15rem; }
.sensor-name { color: var(--text); }
.sensor-chip-id { color: var(--text-muted); font-size: 0.85em; }
.sensor-channels { color: var(--text-muted); font-size: 0.76rem; }
.sensor-readings { display: flex; flex-wrap: wrap; gap: 0.4rem; }
.sensor-readings-lines { flex-direction: column; align-items: stretch; }
.sensor-card.block-sensor-card .reading { background: transparent; }
.sensor-readings-lines .reading { display: inline-flex; align-items: center; }
.reading { font-size: 0.8rem; color: var(--text-muted); background: var(--bg); padding: 0.2rem 0.5rem; border-radius: 4px; }
.reading:has(> .pct-color) { position: relative; display: inline-flex; align-items: center; min-height: 28px; padding-inline-end: 1.15rem; }
.sensor-readings-lines .reading:has(> .pct-color) { min-height: 0; padding-inline-end: 0.5rem; }
.sensor-readings-lines .reading > .pct-color {
  position: static;
  order: -1;
  flex: none;
  width: 2.55em;
  height: 0.85em;
  margin-inline-end: 0.4rem;
}

.reading.muted { color: var(--text-faint); }
.ago { color: var(--text-faint); font-size: 0.92em; margin-left: 0.3rem; }
.msg-num { color: var(--text-faint); font-size: 0.92em; }
.reading.immersion-warning { color: var(--danger); background: #3a1518; font-weight: 600; }
.reading-value.threshold-alarm { color: var(--danger); font-weight: 700; }
.sensor-config { margin-top: 0.5rem; }
.sensor-card.linked { border: 1px solid var(--success); }
.sensor-card.block-sensor-card { border: 1px solid var(--accent); border-radius: 0 0 12px 12px; }
.telemetry-row { display: flex; gap: 1rem; flex-wrap: wrap; }
.telemetry-row.muted { color: var(--text-faint); }
.trust-line { font-size: 0.82rem; line-height: 1.45; margin: 0 0 0.8rem; padding: 0.5rem 0.75rem; border: 1px solid var(--warn); border-left-width: 4px; border-radius: 8px; }
.trust-line b { color: var(--warn); }
.admin-locked { font-size: 0.78rem; line-height: 1.45; color: var(--text-dim); margin: 0 0 0.6rem; }
.t-item { font-size: 0.85rem; color: var(--text-muted); }
.t-item b { color: var(--text); }
.vacc-toggle { display: inline-flex; align-items: center; gap: 0.45rem; margin-bottom: 0.75rem; cursor: pointer; }
.vacc-toggle input { margin: 0; }
.empty.small { color: var(--text-faint); text-align: center; padding: 1rem; font-size: 0.85rem; }
.range-select { display: flex; gap: 0.5rem; margin-bottom: 1rem; flex-wrap: wrap; }
.range-select > button { flex: 1 1 auto; }
.custom-range { display: flex; gap: 0.6rem; align-items: center; flex-wrap: wrap; margin-bottom: 1rem; padding: 0.6rem 0.8rem; background: var(--bg-card); border-radius: 10px; }
.custom-range label { display: flex; align-items: center; gap: 0.4rem; color: var(--text-muted); font-size: 0.78rem; }
.custom-range input { background: var(--bg); border: 1px solid var(--border-soft); border-radius: 6px; color: var(--text); font-size: 0.8rem; padding: 0.3rem 0.5rem; }
.zone-label { color: var(--text-faint); font-size: 0.72rem; }
.range-hint { color: var(--text-faint); font-size: 0.72rem; margin: -0.35rem 0 0.8rem; }
.stats-summary { display: flex; flex-wrap: wrap; column-gap: 1.8rem; row-gap: 0.3rem; margin-bottom: 1rem; font-size: 0.85rem; color: var(--text-muted); }
.stats-summary .ongoing { color: var(--danger); font-weight: 600; }
.chart-section { margin-bottom: 1.5rem; }
.chart-section h4 { color: var(--text-dim); font-size: 0.8rem; margin-bottom: 0.3rem; }
/* Палец вместо курсора: кнопки каналов крупнее и с чёткой рамкой. */
@media (hover: none) {
  .relay-actions { gap: 0.6rem; }
  .relay-switch, .relay-actions .relay-settings { min-height: 2.6rem; }
  .relay-actions .relay-settings { min-height: 2.6rem; font-size: 0.85rem; }
  .sensor-card-actions { gap: 0.6rem; }
  .sensor-card-actions .relay-settings { min-height: 2.6rem; }
}
</style>
