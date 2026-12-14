# Deploy POTCLIP to an existing EC2 instance

This deploy workflow is prepared for an EC2 host that already has Docker Engine and the Docker Compose plugin. It does not create AWS resources and does not change Security Groups.

## GitHub repository secrets

Add these under Settings → Secrets and variables → Actions → New repository secret:

- `POTCLIP_EC2_HOST`: public IPv4 or DNS of the EC2 instance.
- `POTCLIP_EC2_USER`: SSH user (commonly `ubuntu` or `ec2-user`, depending on AMI).
- `POTCLIP_EC2_SSH_KEY`: private SSH key for that instance. Never commit it to the repository or paste it into chat.
- `POTCLIP_API_KEY`: long random secret used by the Android app.
- Optional `POTCLIP_EC2_PORT`: SSH port; defaults to 22.

Then run Actions → POTCLIP Server Deploy (EC2) → Run workflow.

## Public HTTPS test URL

The compose stack starts a Cloudflare Quick Tunnel. It prints a temporary `https://....trycloudflare.com` URL in the tunnel logs. Copy that URL into the Android app's server address field. Quick Tunnel URLs are temporary and can change after a restart; this is for testing, not a stable production hostname.

The API key is required for all job and file endpoints. Do not expose the server without a strong key. The server stores downloaded source videos and outputs in a Docker volume; monitor disk usage and delete old job data when no longer needed.

## Resource note

Whisper tiny + FFmpeg can use substantial CPU/RAM. The compose file limits the service to 2 CPU cores and 3 GB RAM; the EC2 instance needs enough free memory and disk. No paid cloud resources are created by this workflow. AWS instance/storage/network charges, if any, depend on the existing AWS account and instance.
