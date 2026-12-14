import { useState } from 'react'
import type { FormEvent } from 'react'
import { Button, Card, Field } from '../../ui'
import styles from './page.module.css'

interface LoginCardProps {
  busy: boolean
  onLogin: (username: string, password: string) => Promise<string | null>
}

export function LoginCard({ busy, onLogin }: LoginCardProps) {
  const [username, setUsername] = useState('')
  const [password, setPassword] = useState('')
  const [error, setError] = useState('')

  const handleSubmit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault()
    if (busy) {
      return
    }
    if (!username.trim() || !password) {
      setError('请输入用户名和密码')
      return
    }
    setError('')
    const message = await onLogin(username, password)
    if (message) {
      setError(message)
    }
  }

  return (
    <div className={styles.loginArea}>
      <Card className={styles.loginCard}>
        <div className={styles.loginHeading}>
          <h2 className={styles.loginTitle}>登录账户</h2>
          <p className={styles.loginDescription}>使用账户登录管理控制台。</p>
        </div>
        <form className={styles.loginForm} onSubmit={handleSubmit} noValidate>
          <Field
            label="用户名"
            value={username}
            onChange={(value) => {
              setUsername(value)
              if (error) {
                setError('')
              }
            }}
            autoComplete="username"
            fullWidth
            disabled={busy}
          />
          <Field
            label="密码"
            type="password"
            value={password}
            onChange={(value) => {
              setPassword(value)
              if (error) {
                setError('')
              }
            }}
            autoComplete="current-password"
            fullWidth
            disabled={busy}
          />
          <p className={styles.loginError} role={error ? 'alert' : undefined}>
            {error}
          </p>
          <Button tone="primary" type="submit" className={styles.loginSubmit} disabled={busy}>
            {busy ? '登录中…' : '登录'}
          </Button>
        </form>
      </Card>
    </div>
  )
}
