import type { HostError } from '../../app'
import { AlertTriangleIcon, Button, Card, EmptyState } from '../../ui'
import styles from './page.module.css'

interface ReadErrorCardProps {
  title: string
  error: HostError
  busy: boolean
  onRetry: () => void
}

/** 读失败不落成空表：明确说明失败原因，并给一次重试 */
export function ReadErrorCard({ title, error, busy, onRetry }: ReadErrorCardProps) {
  return (
    <Card grow>
      <div className={styles.stateArea}>
        <EmptyState
          title={title}
          description={`${error.code}: ${error.message}`}
          icon={<AlertTriangleIcon />}
          action={
            <Button tone="secondary" disabled={busy} onClick={onRetry}>
              重试
            </Button>
          }
        />
      </div>
    </Card>
  )
}

export function LoadingCard({ title, description }: { title: string; description?: string }) {
  return (
    <Card grow>
      <div className={styles.stateArea}>
        <EmptyState title={title} description={description} />
      </div>
    </Card>
  )
}
