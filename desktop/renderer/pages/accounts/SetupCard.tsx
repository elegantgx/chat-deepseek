import { useState } from 'react'
import type { FormEvent } from 'react'
import { Button, Card, Field } from '../../ui'
import { USERNAME_PATTERN, passwordBytes } from './validation'
import styles from './page.module.css'

interface SetupCardProps {
  busy: boolean
  onSetup: (username: string, password: string) => Promise<string | null>
}

interface SetupErrors {
  username?: string
  password?: string
  confirm?: string
}

/**
 * 首次使用：数据目录里还没有活动 Owner 时显示。没有账户可登录，
 * 所以这里不能只放登录表单；创建成功会直接建立 ipc 登录态。
 */
export function SetupCard({ busy, onSetup }: SetupCardProps) {
  const [username, setUsername] = useState('')
  const [password, setPassword] = useState('')
  const [confirm, setConfirm] = useState('')
  const [errors, setErrors] = useState<SetupErrors>({})
  const [failure, setFailure] = useState('')

  const clear = (field: keyof SetupErrors) => {
    if (errors[field]) {
      setErrors((prev) => ({ ...prev, [field]: undefined }))
    }
    if (failure) {
      setFailure('')
    }
  }

  const handleSubmit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault()
    if (busy) {
      return
    }
    const name = username.trim()
    const next: SetupErrors = {}
    if (!name) {
      next.username = '请输入用户名'
    } else if (!USERNAME_PATTERN.test(name)) {
      next.username = '用户名只能包含字母、数字或 . _ -（1–64 位）'
    }
    if (!password) {
      next.password = '请输入密码'
    } else if (passwordBytes(password) < 8) {
      next.password = '密码至少 8 字节'
    } else if (passwordBytes(password) > 1024) {
      next.password = '密码不能超过 1024 字节'
    }
    if (!confirm) {
      next.confirm = '请再次输入密码'
    } else if (confirm !== password) {
      next.confirm = '两次输入的密码不一致'
    }
    setErrors(next)
    if (next.username || next.password || next.confirm) {
      return
    }
    setFailure('')
    const message = await onSetup(name, password)
    if (message) {
      setFailure(message)
    }
  }

  return (
    <div className={styles.loginArea}>
      <Card className={styles.setupCard}>
        <div className={styles.loginHeading}>
          <h2 className={styles.loginTitle}>创建第一个用户</h2>
          <p className={styles.loginDescription}>
            还没有任何账户。先创建一个所有者账户，用于登录 Web 端和桌面端。
          </p>
        </div>
        <form className={styles.loginForm} onSubmit={handleSubmit} noValidate>
          <Field
            label="用户名"
            value={username}
            onChange={(value) => {
              setUsername(value)
              clear('username')
            }}
            autoComplete="username"
            fullWidth
            disabled={busy}
            error={errors.username}
          />
          <Field
            label="密码"
            type="password"
            value={password}
            onChange={(value) => {
              setPassword(value)
              clear('password')
            }}
            autoComplete="new-password"
            fullWidth
            disabled={busy}
            error={errors.password}
            hint={errors.password ? undefined : '至少 8 字节'}
          />
          <Field
            label="确认密码"
            type="password"
            value={confirm}
            onChange={(value) => {
              setConfirm(value)
              clear('confirm')
            }}
            autoComplete="new-password"
            fullWidth
            disabled={busy}
            error={errors.confirm}
          />
          <p className={styles.loginError} role={failure ? 'alert' : undefined}>
            {failure}
          </p>
          <Button tone="primary" type="submit" className={styles.loginSubmit} disabled={busy}>
            {busy ? '创建中…' : '创建并登录'}
          </Button>
        </form>
      </Card>
    </div>
  )
}
