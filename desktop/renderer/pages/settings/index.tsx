import { useEffect, useRef, useState } from 'react'
import { PageBody, PageHead, useTheme, useToast } from '../../app'
import { Button, Toast } from '../../ui'
import { AboutCard } from './AboutCard'
import { AppearanceCard } from './AppearanceCard'
import { ConnectionCard } from './ConnectionCard'
import type { ConnectionMode } from './ConnectionCard'
import { InstallDialog } from './InstallDialog'
import { ServiceCard } from './ServiceCard'
import { UninstallDialog } from './UninstallDialog'
import { useServiceUnit } from './useServiceUnit'
import { useSettingsForm } from './useSettingsForm'
import { useWriteGate } from './useWriteGate'
import styles from './settings.module.css'

export function SettingsPage() {
  const { choice: theme, setChoice } = useTheme()
  const { toast, showToast } = useToast()
  // 配置、数据目录、服务安装共用一个写锁，双击只会落一次盘
  const writeGate = useWriteGate()
  const { form, dataDir, actions } = useSettingsForm({ showToast, writeGate })
  const service = useServiceUnit({ showToast, writeGate })

  /** 滚动条只在翻页时出现，见 settings.module.css 的 .scrolling */
  const [scrolling, setScrolling] = useState(false)
  /** 滚动停止计时器：连续滚动时不断后推，停稳 800ms 后才淡出 */
  const scrollEndTimer = useRef<number | null>(null)

  // 页面卸载时停掉淡出计时器，避免 setState 落到已卸载的组件上
  useEffect(() => {
    return () => {
      if (scrollEndTimer.current !== null) {
        window.clearTimeout(scrollEndTimer.current)
      }
    }
  }, [])

  const busy = actions.saving || service.busy
  const formDisabled = !form.ready || busy || form.configLoading
  const dataDirDisabled = formDisabled || !dataDir.editable || dataDir.loading
  const saveDisabled =
    !form.ready || busy || form.configLoading || !actions.dirty || actions.hasErrors

  /** 滚动中给容器挂 .scrolling；计时器只在第一次滚动时创建，之后每次事件后推结束时间。 */
  function handleScroll() {
    if (scrollEndTimer.current === null) {
      setScrolling(true)
    } else {
      window.clearTimeout(scrollEndTimer.current)
    }
    scrollEndTimer.current = window.setTimeout(() => {
      scrollEndTimer.current = null
      setScrolling(false)
    }, 800)
  }

  function handleConnectionMode(mode: ConnectionMode) {
    if (mode === 'ssh') {
      showToast('error', 'SSH 连接暂不支持，请使用本地连接')
    }
  }

  function handleOpenInstall() {
    // 写锁是页面级共享的：保存设置在途时也不能再开安装对话框
    if (busy) {
      return
    }
    service.install.openDialog()
  }

  return (
    <>
      <PageHead
        title="设置"
        actions={
          <Button
            className={styles.saveButton}
            onClick={actions.save}
            disabled={saveDisabled}
            title={actions.saveTitle}
          >
            {actions.saving ? '保存中…' : '保存设置'}
          </Button>
        }
      />
      <PageBody>
        <div
          className={scrolling ? `${styles.settings} ${styles.scrolling}` : styles.settings}
          onScroll={handleScroll}
        >
          <section className={styles.group}>
            <h2 className={styles.groupLabel}>连接</h2>
            <ConnectionCard
              form={form}
              dataDir={dataDir}
              formDisabled={formDisabled}
              dataDirDisabled={dataDirDisabled}
              onConnectionMode={handleConnectionMode}
            />
          </section>

          <section className={styles.group}>
            <h2 className={styles.groupLabel}>外观</h2>
            <AppearanceCard theme={theme} onChange={setChoice} />
          </section>

          <section className={styles.group}>
            <h2 className={styles.groupLabel}>服务</h2>
            <ServiceCard
              view={service.view}
              busy={busy}
              onInstall={handleOpenInstall}
              onUninstall={service.uninstall.openDialog}
            />
          </section>

          <section className={styles.group}>
            <h2 className={styles.groupLabel}>关于</h2>
            <AboutCard version={service.meta.version} />
          </section>
        </div>

        {toast === null ? null : (
          <div className={styles.toastLayer}>
            <Toast tone={toast.tone}>{toast.message}</Toast>
          </div>
        )}

        <InstallDialog
          state={service.install}
          linger={service.linger}
          dataDir={service.meta.dataDir}
          listen={service.meta.listen}
          onClose={service.install.close}
        />

        <UninstallDialog
          open={service.uninstall.open}
          busy={service.uninstall.busy}
          onClose={service.uninstall.close}
          onConfirm={service.uninstall.confirm}
        />
      </PageBody>
    </>
  )
}
