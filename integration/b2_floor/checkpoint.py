def run_checkpoint(capture, detect, publisher, task_id):
    """Call once per B2 visit with a ROS2 SayText publisher and a fresh-frame callback."""
    for attempt in (1, 2):
        response = detect(capture(), attempt)
        if response["action"] != "retry":
            break
    if response["alarm"]:
        from ylhb_interfaces.msg import SayText
        publisher.publish(SayText(task_id=task_id, text="B 房间发现疑似漏水",
                                  priority=5, interrupt=False))
    return response
